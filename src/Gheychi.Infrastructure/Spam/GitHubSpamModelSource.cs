using System.Net;
using System.Security.Cryptography;
using System.Text;
using Gheychi.Core.Spam;

namespace Gheychi.Infrastructure.Spam;

/// <summary>Models published as GitHub releases of the dataset repository, by its train workflow.</summary>
public sealed class GitHubSpamModelSource : ISpamModelSource
{
    public const string Repository = "MahdiyarGHD/sms-spam-dataset";

    // Release download links rather than the GitHub API, which limits unauthenticated clients to 60 requests an hour per IP.
    private const string LatestManifestUrl = $"https://github.com/{Repository}/releases/latest/download/{SpamModelManifest.FileName}";
    private static readonly TimeSpan TransferTimeout = TimeSpan.FromMinutes(2);

    private readonly HttpClient _http;
    private readonly string _downloadDirectory;

    public GitHubSpamModelSource(HttpClient http, string downloadDirectory)
    {
        _http = http;
        _downloadDirectory = downloadDirectory;
    }

    public async Task<SpamModelRelease?> GetLatestAsync(CancellationToken cancellationToken = default)
    {
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        deadline.CancelAfter(TransferTimeout);
        using var response = await _http.GetAsync(LatestManifestUrl, HttpCompletionOption.ResponseHeadersRead, deadline.Token);
        if (response.StatusCode == HttpStatusCode.NotFound)
            return null;
        response.EnsureSuccessStatusCode();

        try
        {
            await using var body = await response.Content.ReadAsStreamAsync(deadline.Token);
            var buffer = new byte[SpamModelManifest.MaxManifestBytes + 1];
            var length = await body.ReadAtLeastAsync(buffer, buffer.Length, false, deadline.Token);
            var manifest = SpamModelManifest.Parse(buffer[..length]);
            return manifest is { Size: { } size, Sha256: not null }
                ? new SpamModelRelease(manifest.Version, size, Encoding.UTF8.GetString(buffer, 0, length))
                : null;
        }
        catch (InvalidDataException ex)
        {
            System.Diagnostics.Debug.WriteLine($"The published spam model is not usable by this app: {ex.Message}");
            return null;
        }
    }

    public async Task<Stream> DownloadAsync(SpamModelRelease release, CancellationToken cancellationToken = default)
    {
        var manifest = SpamModelManifest.Parse(Encoding.UTF8.GetBytes(release.Manifest));
        if (manifest.Version != release.Version || manifest.Size != release.Size || manifest.Sha256 is null)
            throw new InvalidDataException("The spam model release does not match its manifest.");

        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        deadline.CancelAfter(TransferTimeout);
        Directory.CreateDirectory(_downloadDirectory);
        var path = Path.Combine(_downloadDirectory, $"spam-model-{manifest.Version}-{Guid.NewGuid():N}.download");
        try
        {
            // By tag rather than "latest": a release published since the check would pair this manifest with another model.
            var url = $"https://github.com/{Repository}/releases/download/model-v{manifest.Version}/{manifest.ModelFile}";
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            using (var response = await _http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, deadline.Token))
            {
                response.EnsureSuccessStatusCode();
                if (response.Content.Headers.ContentLength is { } expected && expected != release.Size)
                    throw new InvalidDataException("The spam model's advertised size does not match its manifest.");

                await using var body = await response.Content.ReadAsStreamAsync(deadline.Token);
                await using var file = File.Create(path);
                var buffer = new byte[81920];
                var remaining = release.Size;
                while (remaining > 0)
                {
                    var read = await body.ReadAsync(buffer.AsMemory(0, (int)Math.Min(remaining, buffer.Length)), deadline.Token);
                    if (read == 0)
                        throw new InvalidDataException("The downloaded spam model ended before its declared size.");
                    hash.AppendData(buffer, 0, read);
                    await file.WriteAsync(buffer.AsMemory(0, read), deadline.Token);
                    remaining -= read;
                }
                if (await body.ReadAsync(buffer.AsMemory(0, 1), deadline.Token) != 0)
                    throw new InvalidDataException("The downloaded spam model exceeded its declared size.");
            }

            if (!string.Equals(Convert.ToHexString(hash.GetHashAndReset()), manifest.Sha256, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("The downloaded spam model does not match its manifest's SHA-256.");

            return new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete, 81920,
                FileOptions.Asynchronous | FileOptions.DeleteOnClose);
        }
        catch
        {
            File.Delete(path);
            throw;
        }
    }
}
