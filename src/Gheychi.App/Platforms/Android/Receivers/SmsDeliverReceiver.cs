using Android.App;
using Android.Content;
using Android.Provider;
using Gheychi.App.Platforms.Android.Notifications;
using Gheychi.Core.Spam;

namespace Gheychi.App.Platforms.Android.Receivers;

[BroadcastReceiver(
    Name = "com.neuralstring.gheychilite.SmsDeliverReceiver",
    Permission = "android.permission.BROADCAST_SMS",
    Exported = true)]
[IntentFilter(["android.provider.Telephony.SMS_DELIVER"])]
public class SmsDeliverReceiver : BroadcastReceiver
{
    private const string LogTag = "Gheychi.Sms";

    public static event Action<long>? SmsReceived;

    /// <summary>A message was quarantined as spam. Raised on the main thread.</summary>
    public static event Action<SpamMessage>? SpamReceived;

    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context is null || intent is null || intent.Action != "android.provider.Telephony.SMS_DELIVER")
            return;

        var receivedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        try
        {
            var messages = Telephony.Sms.Intents.GetMessagesFromIntent(intent);
            if (messages?.FirstOrDefault(m => m is not null) is not { } first)
            {
                if (IsOrderedBroadcast)
                    ResultCode = (Result)SmsIntentResult.GenericError;
                return;
            }

            // A long SMS arrives as several PDUs in one intent; they are one message.
            var body = string.Concat(messages.Where(m => m is not null).Select(m => m.DisplayMessageBody));
            var address = first.DisplayOriginatingAddress ?? string.Empty;
            var sentAt = first.TimestampMillis;
            var subId = ReadSubscriptionId(intent);

            var appContext = context.ApplicationContext ?? context;
            var ordered = IsOrderedBroadcast;
            var pending = GoAsync();
            _ = Task.Run(async () =>
            {
                var handled = false;
                try
                {
                    handled = await IncomingSmsHandler.HandleAsync(
                        appContext, address, body, receivedAt, sentAt, subId, RaiseSmsReceived, RaiseSpamReceived);
                }
                catch (Exception ex)
                {
                    global::Android.Util.Log.Error(LogTag, $"SMS handling failed: {ex.GetType().Name}");
                }
                finally
                {
                    try
                    {
                        if (!handled && ordered && pending is not null)
                            pending.ResultCode = (Result)SmsIntentResult.GenericError;
                    }
                    finally
                    {
                        pending?.Finish();
                    }
                }
            });
        }
        catch (Exception ex)
        {
            global::Android.Util.Log.Error(LogTag, $"SMS decoding failed: {ex.GetType().Name}");
            if (IsOrderedBroadcast)
                ResultCode = (Result)SmsIntentResult.GenericError;
        }
    }

    // Runs on the main thread: a subscriber exception here would kill the app.
    internal static void RaiseSmsReceived(long threadId)
    {
        try
        {
            SmsReceived?.Invoke(threadId);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"SmsReceived handler failed: {ex}");
        }
    }

    private static void RaiseSpamReceived(SpamMessage message)
    {
        try
        {
            SpamReceived?.Invoke(message);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"SpamReceived handler failed: {ex}");
        }
    }

    private static int ReadSubscriptionId(Intent intent)
    {
        // Older devices and current Android use different keys and numeric representations.
        using var extras = intent.Extras;
        return ReadId("subscription") is var legacy and >= 0 ? legacy : ReadId("android.telephony.extra.SUBSCRIPTION_INDEX");

        int ReadId(string key)
        {
#pragma warning disable CA1422
            using var value = extras?.Get(key);
#pragma warning restore CA1422
            return value is Java.Lang.Number number && number.LongValue() is var id and >= 0 and <= int.MaxValue
                ? (int)id
                : -1;
        }
    }
}
