using Gheychi.Core.Models;
using Gheychi.Core.Services;
using Gheychi.Infrastructure.Data;
using Xunit;

namespace Gheychi.Infrastructure.Tests;

public sealed class TrashRepositoryTests : IDisposable
{
    private readonly string _path = Path.Combine(Path.GetTempPath(), $"gheychi-trash-{Guid.NewGuid():N}.db");

    public void Dispose() => File.Delete(_path);

    [Fact]
    public async Task BackupRetryKeepsOneCopyPerProviderRow()
    {
        var trash = new TrashRepository(_path);
        var sms = new TrashedMessage(0, "fixture", "سلام 🌿", 2000, SmsStatusHelper.TypeInbox, 2, 6000,
            SentMillis: 1500, SourceId: 12, WasUnread: true);

        Assert.True(await trash.AddAsync([sms, sms with { SourceId = 13 }]));
        Assert.True(await trash.AddAsync([sms with { TrashedAtMs = 6100 }]));

        var entries = await trash.GetAllAsync();
        Assert.Equal(2, entries.Count);
        var restored = entries.Single(entry => entry.SourceId == sms.SourceId);
        Assert.Equal(sms with { Id = restored.Id }, restored);
        await trash.DeleteAsync([restored.Id]);
        Assert.Equal(13, Assert.Single(await trash.GetAllAsync()).SourceId);
    }

    [Fact]
    public async Task OlderTrashSchemaRetainsItsRows()
    {
        SQLitePCL.Batteries_V2.Init();
        using (var original = new SQLite.SQLiteConnection(_path))
        {
            original.Execute("CREATE TABLE TrashMessage (Id integer primary key autoincrement not null, Address varchar, Body varchar, DateMs integer, Type integer, SubId integer, TrashedAtMs integer)");
            original.Execute("INSERT INTO TrashMessage (Address, Body, DateMs, Type, SubId, TrashedAtMs) VALUES ('fixture', 'old SMS', 2000, 1, 1, 4000)");
        }

        var trash = new TrashRepository(_path);
        var previous = Assert.Single(await trash.GetAllAsync());
        Assert.Equal("old SMS", previous.Body);
        Assert.Equal(0, previous.SentMillis);
        Assert.Equal(0, previous.SourceId);
        Assert.False(previous.WasUnread);
    }
}
