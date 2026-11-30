using Android.App;
using Android.Content;
using Gheychi.App.Platforms.Android.Services;
using Gheychi.Core.Services;
using TelephonySmsMessage = Android.Telephony.SmsMessage;

namespace Gheychi.App.Platforms.Android.Receivers;

// Declared in the manifest: a delivery report can arrive hours later, long after the process that sent the message is gone.
[BroadcastReceiver(
    Name = "com.neuralstring.gheychilite.SmsDeliveredReceiver",
    Enabled = true,
    Exported = false)]
[IntentFilter([SmsSendTracker.ActionSmsDelivered])]
public sealed class SmsDeliveredReceiver : BroadcastReceiver
{
    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context is null || intent?.Action != SmsSendTracker.ActionSmsDelivered)
            return;

        var rowId = intent.GetLongExtra(SmsSendTracker.ExtraRowId, 0);
        if (rowId <= 0)
            return;

        try
        {
            var attempt = intent.GetLongExtra(SmsSendTracker.ExtraAttempt, 0);
            if (!AndroidSmsService.IsCurrentOutgoingAttempt(context, rowId, attempt))
            {
                SmsDeliveryTally.ForgetDelivered(rowId, attempt);
                return;
            }
            var part = intent.GetIntExtra(SmsSendTracker.ExtraPart, 0);
            var parts = intent.GetIntExtra(SmsSendTracker.ExtraParts, 1);
            var outcome = ReadOutcome(intent, out var status, out var format);
            switch (outcome)
            {
                case DeliveryOutcome.Delivered:
                    if (SmsDeliveryTally.Delivered(rowId, attempt, part, parts))
                    {
                        AndroidSmsService.MarkDelivered(context, rowId, attempt);
                        SmsDeliveryTally.ForgetDelivered(rowId, attempt);
                    }
                    break;
                case DeliveryOutcome.Failed:
                    var detail = SmsFailureReason.DescribeReportFailure(
                        status, format, part + 1, parts);
                    global::Android.Util.Log.Warn(SmsSendTracker.LogTag, $"Delivery failed, row {rowId}: {detail}");
                    SmsFailureStore.Record(context, rowId, status, detail);
                    SmsDeliveryTally.ForgetDelivered(rowId, attempt);
                    AndroidSmsService.MarkDeliveryFailed(context, rowId, attempt);
                    break;
            }
        }
        catch (Exception ex)
        {
            global::Android.Util.Log.Warn(SmsSendTracker.LogTag, $"Could not process delivery callback: {ex.GetType().Name}");
        }
    }

    // A report that the carrier is still trying, or that carries nothing readable, changes nothing: the final one follows.
    private static DeliveryOutcome ReadOutcome(Intent intent, out int status, out string? format)
    {
        status = -1;
        format = intent.GetStringExtra("format");
        var pdu = intent.GetByteArrayExtra("pdu");
        if (pdu is null || pdu.Length == 0)
            return DeliveryOutcome.Pending;

#pragma warning disable CA1422
        var report = format is null ? TelephonySmsMessage.CreateFromPdu(pdu) : TelephonySmsMessage.CreateFromPdu(pdu, format);
#pragma warning restore CA1422
        if (report is null)
            return DeliveryOutcome.Pending;

        status = report.Status;
        return SmsStatusHelper.ClassifyReport(status);
    }
}
