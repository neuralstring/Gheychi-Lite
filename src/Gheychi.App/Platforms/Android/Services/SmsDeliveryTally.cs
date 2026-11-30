using Android.Content;
using System.Globalization;

namespace Gheychi.App.Platforms.Android.Services;

/// <summary>
/// Radio callbacks for a long SMS can arrive in any order, with duplicates, across process restarts.
/// Persists distinct parts before the broadcast is finished.
/// </summary>
internal static class SmsDeliveryTally
{
    private static readonly object Gate = new();

    private static ISharedPreferences Store =>
        global::Android.App.Application.Context.GetSharedPreferences("gheychi_delivery_tally", FileCreationMode.Private)!;

    public static bool Sent(string token, int part, int parts) => Record("sent:" + token, part, parts);

    public static bool Delivered(long rowId, long attempt, int part, int parts) => Record(DeliveryKey(rowId, attempt), part, parts);

    private static bool Record(string key, int part, int parts)
    {
        if (part < 0 || part >= parts)
            return false;

        if (parts <= 1)
            return true;

        lock (Gate)
        {
            var store = Store;
            var received = new HashSet<string>(store.GetStringSet(key, []) ?? []);
            received.Add(part.ToString(CultureInfo.InvariantCulture));
            return store.Edit()!.PutStringSet(key, received)!.Commit() && received.Count == parts;
        }
    }

    public static void ForgetSent(string token) => Forget("sent:" + token);

    public static void ForgetDelivered(long rowId, long attempt) => Forget(DeliveryKey(rowId, attempt));

    private static void Forget(string key)
    {
        lock (Gate)
        {
            if (Store.Contains(key))
                Store.Edit()!.Remove(key)!.Commit();
        }
    }

    private static string DeliveryKey(long rowId, long attempt) => FormattableString.Invariant($"delivery:{rowId}:{attempt}");
}
