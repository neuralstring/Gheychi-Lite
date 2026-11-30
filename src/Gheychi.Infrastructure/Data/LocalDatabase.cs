using SQLite;

namespace Gheychi.Infrastructure.Data;

internal static class LocalDatabase
{
    static LocalDatabase() => SQLitePCL.Batteries_V2.Init();

    public static SQLiteAsyncConnection Connect(string path) =>
        new(path, SQLiteOpenFlags.ReadWrite | SQLiteOpenFlags.Create | SQLiteOpenFlags.FullMutex);
}
