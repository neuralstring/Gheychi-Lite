using System.Globalization;
using Android.Content;
using Android.Provider;
using Gheychi.App.Services;
using Gheychi.Core.Notifications;
using Gheychi.Core.Services;
using Gheychi.Core.Spam;

namespace Gheychi.App.Platforms.Android.Notifications;

/// <summary>Persists incoming SMS before classification, clipboard work, or notification queries.</summary>
internal static class IncomingSmsHandler
{
    // A cold model took up to five seconds on the Android 6 test phone. Leave time for the rest of the broadcast.
    private static readonly TimeSpan SpamCheckBudget = TimeSpan.FromSeconds(6);

    /// <param name="timestampMillis">The phone's wall clock when the delivery broadcast arrived.</param>
    /// <param name="sentMillis">When the sender's carrier says it was sent (the PDU timestamp).</param>
    public static async Task<bool> HandleAsync(Context context, string address, string body, long timestampMillis, long sentMillis, int subId,
        Action<long> raiseReceived, Action<SpamMessage> raiseSpamReceived)
    {
        var services = IPlatformApplication.Current?.Services;
        try
        {
            if (services?.GetService<IBlockedSenders>()?.IsBlocked(address) == true)
                return true;
        }
        catch (Exception)
        {
            // When block settings cannot be read, keep the message.
        }

        // Android does not write incoming SMS on behalf of the default app. Do this even if the classifier is
        // cold or the process is under a broadcast deadline. The sender's clock is saved separately as date_sent.
        using var row = Insert(context, address, body, timestampMillis, subId, read: false, sentMillis);
        if (row is null)
            return false;

        try
        {
            var code = TextLinker.FindOtp(body);
            // Do not hide confident verification codes or hold up Android's own code suggestions while the model warms.
            if (code is { IsConfident: true })
            {
                if (code is { Kind: OtpKind.DynamicPassword } password && AppPreferences.AutoCopyDynamicPassword)
                    OtpClipboard.CopyWithFeedback(context, password.Code);
            }
            else
            {
                using var budget = new CancellationTokenSource(SpamCheckBudget);
                var spam = await QuarantineIfSpamAsync(context, services, row, address, body, timestampMillis, sentMillis, subId, budget.Token);
                if (spam is not null)
                {
                    MainThread.BeginInvokeOnMainThread(() => raiseSpamReceived(spam));
                    return true;
                }
            }
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"SMS post-processing failed: {ex.GetType().Name}");
        }

        try
        {
            var threadId = ConversationReader.ReadThreadId(context, row);
            MainThread.BeginInvokeOnMainThread(() => raiseReceived(threadId));
            if (threadId > 0)
            {
                var message = new IncomingMessage(threadId, address, body, timestampMillis, subId);
                var decision = services?.GetService<NotificationPolicy>()?.Decide(message) ?? NotificationDecision.Show;
                if (decision != NotificationDecision.Suppress)
                    MessageNotifier.Show(context, message, silent: decision == NotificationDecision.Silent);
            }
        }
        catch (Exception ex)
        {
            global::Android.Util.Log.Warn("Gheychi.Sms", $"Could not post incoming SMS alert: {ex.GetType().Name}");
        }
        return true;
    }

    /// <summary>Moves the inbox copy only after the spam copy is saved. An interrupted move can leave a duplicate.</summary>
    private static async Task<SpamMessage?> QuarantineIfSpamAsync(Context context, IServiceProvider? services,
        global::Android.Net.Uri row, string address, string body, long timestampMillis, long sentMillis, int subId, CancellationToken cancellationToken)
    {
        if (services?.GetService<SpamDetector>() is not { } detector ||
            services.GetService<ISpamMessageRepository>() is not { } repository ||
            services.GetService<ISpamSettings>()?.Enabled != true ||
            Telephony.Sms.ContentUri is not { } smsUri ||
            context.ContentResolver is not { } resolver)
            return null;

        var rowId = ContentUris.ParseId(row);
        if (rowId <= 0)
            return null;

        // Contact/provider lookups and model warmup are also subject to the broadcast budget. The background work
        // can finish harmlessly after a timeout, since it does not own the right to modify either message store.
        var detection = Task.Run(() => detector.DetectAsync(address, body,
            ConversationReader.ReadContactName(context, address) is not null), cancellationToken);
        if (await detection.WaitAsync(cancellationToken) is not { } verdict)
            return null;

        var message = new SpamMessage(0, address, body,
            DateTimeOffset.FromUnixTimeMilliseconds(timestampMillis).LocalDateTime, subId,
            verdict.Score.Probability, verdict.Score.ModelVersion, verdict.Threshold, Unread: true, SentMillis: sentMillis);
        cancellationToken.ThrowIfCancellationRequested();
        var copy = repository.AddAsync(message);
        long id;
        try
        {
            id = await copy.WaitAsync(cancellationToken);
        }
        catch (OperationCanceledException)
        {
            // A slow disk must not hold up the inbox notification. A copy that arrives late
            // cannot authorize removal of the original SMS.
            _ = DiscardLateCopyAsync(repository, copy);
            return null;
        }
        if (id <= 0)
            return null;

        // Use a conditional delete on the collection URI. The Android row-URI delete can ignore the selection.
        // If the user already clicked or protected the row, or a concurrent scan moved it, keep their choice.
        try
        {
            if (cancellationToken.IsCancellationRequested || resolver.Delete(smsUri,
                    "_id = ? AND date = ? AND type = 1 AND locked = 0 AND read = 0 AND address = ? AND body = ?",
                    [rowId.ToString(CultureInfo.InvariantCulture), timestampMillis.ToString(CultureInfo.InvariantCulture), address, body]) != 1)
            {
                await repository.DeleteAsync([id]);
                return null;
            }
        }
        catch (Exception ex)
        {
            // The provider might have committed the deletion even when IPC failed. Keep the backup copy in that case.
            System.Diagnostics.Debug.WriteLine($"Moving spam failed: {ex.GetType().Name}");
            return null;
        }

        message = message with { Id = id };
        try
        {
            if (services.GetService<ISpamStatsRepository>() is { } stats)
                await stats.AddAsync(SpamStats.From(message));
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Recording spam statistics failed: {ex.GetType().Name}");
        }
        return message;
    }

    private static async Task DiscardLateCopyAsync(ISpamMessageRepository repository, Task<long> copy)
    {
        try
        {
            if (await copy.ConfigureAwait(false) is > 0 and var id)
                await repository.DeleteAsync([id]).ConfigureAwait(false);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Discarding late spam copy failed: {ex.GetType().Name}");
        }
    }

    /// <summary>Writes the message to the inbox and returns its thread id, or 0 when it could not be stored.</summary>
    internal static long Store(Context context, string address, string body, long timestampMillis, int subId, bool read = false, long sentMillis = 0)
    {
        using var row = Insert(context, address, body, timestampMillis, subId, read, sentMillis);
        return row is null ? 0 : ConversationReader.ReadThreadId(context, row);
    }

    private static global::Android.Net.Uri? Insert(Context context, string address, string body, long timestampMillis, int subId, bool read, long sentMillis)
    {
        using var values = new ContentValues();
        values.Put(Telephony.Sms.InterfaceConsts.Address, address);
        values.Put(Telephony.Sms.InterfaceConsts.Body, body);
        values.Put(Telephony.Sms.InterfaceConsts.Date, timestampMillis);
        if (sentMillis > 0)
            values.Put(Telephony.Sms.InterfaceConsts.DateSent, sentMillis);
        values.Put(Telephony.Sms.InterfaceConsts.Read, read ? 1 : 0);
        values.Put(Telephony.Sms.InterfaceConsts.Type, (int)SmsMessageType.Inbox);

        // Without sub_id the message is stored with no SIM, and replying/reacting to it later
        // falls back to SIM 1 — on a dual-SIM phone that sends from the wrong number.
        if (subId >= 0)
            values.Put("sub_id", subId);

        try
        {
            var inboxUri = Telephony.Sms.Inbox.ContentUri;
            return inboxUri is null ? null : context.ContentResolver?.Insert(inboxUri, values);
        }
        catch (Exception ex)
        {
            global::Android.Util.Log.Error("Gheychi.Sms", $"SMS insert failed: {ex.GetType().Name}");
            return null;
        }
    }
}
