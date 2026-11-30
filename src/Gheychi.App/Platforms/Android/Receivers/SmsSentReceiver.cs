using Android.App;
using Android.Content;
using Gheychi.App.Platforms.Android.Services;
using Gheychi.Core.Services;

namespace Gheychi.App.Platforms.Android.Receivers;

// Declared in the manifest (not registered at runtime) so a send that finishes after the process
// was killed still reaches us and the stored message does not stay "sending" forever.
[BroadcastReceiver(
    Name = "com.neuralstring.gheychilite.SmsSentReceiver",
    Enabled = true,
    Exported = false)]
[IntentFilter(["com.neuralstring.gheychilite.SMS_SENT"])]
public sealed class SmsSentReceiver : BroadcastReceiver
{
    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context is null || intent?.Action != SmsSendTracker.ActionSmsSent)
            return;

        var token = intent.GetStringExtra(SmsSendTracker.ExtraToken);
        if (string.IsNullOrEmpty(token))
            return;

        try
        {
            var ok = ResultCode == Result.Ok;
            var rowId = intent.GetLongExtra(SmsSendTracker.ExtraRowId, 0);
            var attempt = intent.GetLongExtra(SmsSendTracker.ExtraAttempt, 0);
            var part = intent.GetIntExtra(SmsSendTracker.ExtraPart, 0);
            var parts = intent.GetIntExtra(SmsSendTracker.ExtraParts, 1);
            if (rowId > 0 && !AndroidSmsService.IsCurrentOutgoingAttempt(context, rowId, attempt))
            {
                SmsSendTracker.CompletePart(token, part, ok);
                SmsDeliveryTally.ForgetSent(token);
                return;
            }
            if (!ok)
            {
                var detail = SmsFailureReason.DescribeSendFailure((int)ResultCode, part + 1, parts, intent.GetIntExtra("errorCode", -1));
                global::Android.Util.Log.Warn(SmsSendTracker.LogTag, $"Send failed, row {rowId}: {detail}");
                SmsFailureStore.Record(context, rowId, (int)ResultCode, detail);
            }

            // Persist successes even while the originating process is alive. On restart this completes
            // only after the radio has accepted every distinct part.
            if (rowId > 0 && (!ok || SmsDeliveryTally.Sent(token, part, parts)))
            {
                AndroidSmsService.UpdateOutgoingState(context, rowId, ok, attempt);
                SmsDeliveryTally.ForgetSent(token);
            }
            SmsSendTracker.CompletePart(token, part, ok);
        }
        catch (Exception ex)
        {
            global::Android.Util.Log.Warn(SmsSendTracker.LogTag, $"Could not process send callback: {ex.GetType().Name}");
        }
    }
}
