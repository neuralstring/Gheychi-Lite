using Android.App;
using Android.Content;
using Gheychi.App.Platforms.Android.Notifications;
using Gheychi.App.Platforms.Android.Services;

namespace Gheychi.App.Platforms.Android.Receivers;

/// <summary>The daily spam summary's alarm. Not exported: only this app's own alarm may run it.</summary>
[BroadcastReceiver(Name = "com.neuralstring.gheychilite.SpamDigestReceiver", Exported = false)]
public class SpamDigestReceiver : BroadcastReceiver
{
    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context is null || intent?.Action != SpamDigestNotifier.ActionRun)
            return;

        var pending = GoAsync();
        var appContext = context.ApplicationContext ?? context;
        _ = Task.Run(async () =>
        {
            try
            {
                await SpamDigestNotifier.RunAsync(appContext);
            }
            catch (Exception ex)
            {
                global::Android.Util.Log.Warn("Gheychi.Sms", $"Spam digest failed: {ex.GetType().Name}");
            }
            finally
            {
                pending?.Finish();
            }
        });
    }
}

/// <summary>Alarms are lost on reboot and set in absolute time, so they are set again after a boot or a clock change.</summary>
[BroadcastReceiver(Name = "com.neuralstring.gheychilite.SpamDigestRescheduleReceiver", Exported = false)]
[IntentFilter([
    Intent.ActionBootCompleted,
    Intent.ActionMyPackageReplaced,
    Intent.ActionTimeChanged,
    Intent.ActionTimezoneChanged])]
public class SpamDigestRescheduleReceiver : BroadcastReceiver
{
    public override void OnReceive(Context? context, Intent? intent)
    {
        if (context is null || intent?.Action is not (Intent.ActionBootCompleted or Intent.ActionMyPackageReplaced
                or Intent.ActionTimeChanged or Intent.ActionTimezoneChanged))
            return;

        var pending = GoAsync();
        var appContext = context.ApplicationContext ?? context;
        _ = Task.Run(() =>
        {
            try
            {
                SpamDigestNotifier.Schedule(appContext);
                ScheduledSendAlarm.RescheduleAll(appContext);
            }
            catch (Exception ex)
            {
                global::Android.Util.Log.Warn("Gheychi.Sms", $"Alarm rescheduling failed: {ex.GetType().Name}");
            }
            finally
            {
                pending?.Finish();
            }
        });
    }
}
