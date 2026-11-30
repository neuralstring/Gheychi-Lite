using Gheychi.Core.Spam;
using SQLite;

namespace Gheychi.Infrastructure.Data;

public sealed class SpamMessageRepository : ISpamMessageRepository
{
    private readonly SQLiteAsyncConnection _db;
    private readonly SemaphoreSlim _initLock = new(1, 1);
    private bool _initialized;

    public SpamMessageRepository(string databasePath)
    {
        var dir = Path.GetDirectoryName(databasePath);
        if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir))
            Directory.CreateDirectory(dir);

        _db = LocalDatabase.Connect(databasePath);
    }

    private async Task EnsureInitializedAsync()
    {
        if (_initialized)
            return;

        await _initLock.WaitAsync();
        try
        {
            if (!_initialized)
            {
                await _db.CreateTableAsync<SpamMessageEntity>();
                _initialized = true;
            }
        }
        finally
        {
            _initLock.Release();
        }
    }

    public async Task<long> AddAsync(SpamMessage message)
    {
        try
        {
            await EnsureInitializedAsync();
            var entity = new SpamMessageEntity
            {
                Address = message.Address,
                Body = message.Body,
                TimestampMillis = new DateTimeOffset(message.Timestamp).ToUnixTimeMilliseconds(),
                SentMillis = message.SentMillis,
                SubId = message.SubId,
                Score = message.Score,
                ModelVersion = message.ModelVersion,
                Threshold = message.Threshold,
                ScanId = message.ScanId,
                Unread = message.Unread
            };
            await _db.InsertAsync(entity);
            return entity.Id;
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Storing spam failed: {ex}");
            return 0;
        }
    }

    public async Task<IReadOnlyList<SpamMessage>> GetAllAsync()
    {
        try
        {
            await EnsureInitializedAsync();
            var entities = await _db.Table<SpamMessageEntity>()
                .OrderByDescending(x => x.TimestampMillis)
                .ThenByDescending(x => x.Id)
                .ToListAsync();

            return entities.Select(MapToDomain).ToList();
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Reading spam failed: {ex}");
            return Array.Empty<SpamMessage>();
        }
    }

    private const string ActiveSpam = """
        ((IFNULL(message.ScanId, 0) = 0 AND message.TimestampMillis >= ?)
         OR EXISTS (SELECT 1 FROM SpamScan AS scan
                    WHERE scan.Id = message.ScanId AND scan.AppliedAtMillis > 0 AND scan.AppliedAtMillis >= ?))
        """;

    public async Task<(int Unread, IReadOnlyList<SpamMessage> Messages)> GetSenderAsync(
        IReadOnlyList<string> addresses, DateTime cutoff, bool includeMessages, long beforeTimestampMillis, long beforeId,
        int limit)
    {
        await EnsureInitializedAsync();
        var cutoffMillis = new DateTimeOffset(cutoff).ToUnixTimeMilliseconds();
        var arguments = addresses.Cast<object>().Concat([cutoffMillis, cutoffMillis]).ToArray();
        var placeholders = string.Join(",", addresses.Select(_ => "?"));
        var from = $"FROM SpamMessage AS message WHERE message.Address COLLATE NOCASE IN ({placeholders}) AND {ActiveSpam}";
        var unread = await _db.ExecuteScalarAsync<int>($"SELECT COUNT(*) {from} AND message.Unread = 1", arguments);
        if (!includeMessages)
            return (unread, []);

        var query = $"""
            SELECT * {from}
            AND (message.TimestampMillis < ? OR (message.TimestampMillis = ? AND message.Id < ?))
            ORDER BY message.TimestampMillis DESC, message.Id DESC LIMIT ?
            """;
        var rows = await _db.QueryAsync<SpamMessageEntity>(query,
            [.. arguments, beforeTimestampMillis, beforeTimestampMillis, beforeId, limit]);
        return (unread, rows.Select(MapToDomain).ToList());
    }

    public async Task<IReadOnlyList<string>> GetSenderAddressesAsync()
    {
        await EnsureInitializedAsync();
        var rows = await _db.QueryAsync<SpamMessageEntity>("SELECT DISTINCT Address FROM SpamMessage");
        return rows.Select(row => row.Address).ToList();
    }

    public async Task MarkReadAsync(IEnumerable<long> ids)
    {
        await EnsureInitializedAsync();
        foreach (var chunk in ids.Distinct().Chunk(400))
        {
            var placeholders = string.Join(",", chunk.Select(_ => "?"));
            await _db.ExecuteAsync($"UPDATE SpamMessage SET Unread = 0 WHERE Id IN ({placeholders})", chunk.Cast<object>().ToArray());
        }
    }

    public async Task<IReadOnlyList<SpamMessage>> GetPageAsync(DateTime cutoff, long beforeTimestampMillis, long beforeId, int limit)
    {
        await EnsureInitializedAsync();
        var cutoffMillis = new DateTimeOffset(cutoff).ToUnixTimeMilliseconds();
        const string sql = """
            SELECT * FROM SpamMessage AS message
            WHERE (message.TimestampMillis < ? OR (message.TimestampMillis = ? AND message.Id < ?))
              AND ((IFNULL(message.ScanId, 0) = 0 AND message.TimestampMillis >= ?)
                OR EXISTS (
                    SELECT 1 FROM SpamScan AS scan
                    WHERE scan.Id = message.ScanId AND scan.AppliedAtMillis > 0 AND scan.AppliedAtMillis >= ?
                ))
            ORDER BY message.TimestampMillis DESC, message.Id DESC
            LIMIT ?
            """;
        var rows = await _db.QueryAsync<SpamMessageEntity>(sql, beforeTimestampMillis, beforeTimestampMillis, beforeId,
            cutoffMillis, cutoffMillis, limit);
        return rows.Select(MapToDomain).ToList();
    }

    public async Task<SpamMessage?> GetByIdAsync(long id)
    {
        await EnsureInitializedAsync();
        var row = await _db.FindAsync<SpamMessageEntity>(id);
        return row is null ? null : MapToDomain(row);
    }

    public async Task<bool> HasIncomingAfterAsync(DateTime? seen)
    {
        await EnsureInitializedAsync();
        const string incoming = "SELECT EXISTS(SELECT 1 FROM SpamMessage WHERE IFNULL(ScanId, 0) = 0";
        return seen is { } time
            ? await _db.ExecuteScalarAsync<int>(incoming + " AND TimestampMillis > ?)",
                new DateTimeOffset(time).ToUnixTimeMilliseconds()) != 0
            : await _db.ExecuteScalarAsync<int>(incoming + ")") != 0;
    }

    public async Task DeleteAsync(IEnumerable<long> ids)
    {
        try
        {
            await EnsureInitializedAsync();
            foreach (var chunk in ids.Distinct().Chunk(400))
            {
                var placeholders = string.Join(",", chunk.Select(_ => "?"));
                await _db.ExecuteAsync($"DELETE FROM SpamMessage WHERE Id IN ({placeholders})", chunk.Cast<object>().ToArray());
            }
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Deleting spam failed: {ex}");
        }
    }

    public async Task DeleteAllAsync()
    {
        try
        {
            await EnsureInitializedAsync();
            await _db.DeleteAllAsync<SpamMessageEntity>();
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Deleting spam failed: {ex}");
        }
    }

    public async Task DeleteOlderThanAsync(DateTime cutoff)
    {
        try
        {
            await EnsureInitializedAsync();
            var cutoffMillis = new DateTimeOffset(cutoff).ToUnixTimeMilliseconds();
            await _db.ExecuteAsync("DELETE FROM SpamMessage WHERE IFNULL(ScanId, 0) = 0 AND TimestampMillis < ?", cutoffMillis);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Deleting old spam failed: {ex}");
        }
    }

    public async Task<bool> DeleteScansAsync(IEnumerable<long> scanIds)
    {
        try
        {
            await EnsureInitializedAsync();
            foreach (var chunk in scanIds.Distinct().Where(id => id > 0).Chunk(400))
            {
                var placeholders = string.Join(",", chunk.Select(_ => "?"));
                await _db.ExecuteAsync($"DELETE FROM SpamMessage WHERE ScanId IN ({placeholders})", chunk.Cast<object>().ToArray());
            }
            return true;
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Deleting scanned spam failed: {ex}");
            return false;
        }
    }

    private static SpamMessage MapToDomain(SpamMessageEntity entity) =>
        new(
            entity.Id,
            entity.Address,
            entity.Body,
            DateTimeOffset.FromUnixTimeMilliseconds(entity.TimestampMillis).LocalDateTime,
            entity.SubId,
            entity.Score,
            entity.ModelVersion,
            entity.Threshold,
            entity.ScanId,
            entity.Unread,
            entity.SentMillis);
}
