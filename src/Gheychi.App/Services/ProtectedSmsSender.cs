using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using Gheychi.Core.Services;

namespace Gheychi.App.Services;

internal static class ProtectedSmsSender
{
    private static readonly string? Digest = typeof(ProtectedSmsSender).Assembly
        .GetCustomAttributes<AssemblyMetadataAttribute>()
        .FirstOrDefault(attribute => attribute.Key == "GheychiProtectedSmsSenderSha256")?.Value;

    public static bool Matches(string? address)
    {
        if (string.IsNullOrEmpty(Digest) || string.IsNullOrWhiteSpace(address))
            return false;

        var key = PhoneNumberNormalizer.ToLookupKey(address).ToUpperInvariant();
        if (key.Length == 0)
            return false;

        var digest = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(key)));
        return string.Equals(Digest, digest, StringComparison.OrdinalIgnoreCase);
    }
}
