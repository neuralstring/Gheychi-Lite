#if NATIVE_INBOX
using Android.Content;
using Android.Database;
using Android.OS;
using Gheychi.App.Platforms.Android.Notifications;
using Gheychi.App.Platforms.Android.Receivers;
using Gheychi.App.Platforms.Android.Services;
using Gheychi.App.Services;
using Gheychi.App.ViewModels;
using Gheychi.Core.Models;
using Gheychi.Core.Services;
using Gheychi.Core.Spam;
using Uri = Android.Net.Uri;

namespace Gheychi.App;

// The generated Mono provider runs first (initOrder 1999999999). Android only starts these providers in
// the default process, so the Java inbox can launch without loading Mono, Avalonia or the spam model.
[ContentProvider(
    ["com.neuralstring.gheychilite.managed-services"],
    Name = "com.neuralstring.gheychilite.ManagedServicesProvider",
    Exported = false,
    InitOrder = 1_999_999_998)]
public sealed class ManagedServicesProvider : ContentProvider
{
    internal static readonly Uri SpamChanges = Uri.Parse("content://com.neuralstring.gheychilite.managed-services/spam")!;
    private int _preparingUi;
    private IReadOnlyList<string>? _spamSenderAddresses;
    private int _spamSenderVersion;

    public override bool OnCreate()
    {
        AndroidApp.InitializeServices();
        SmsDeliverReceiver.SpamReceived += OnSpamReceived;
        return true;
    }

    private void OnSpamReceived(SpamMessage message)
    {
        Interlocked.Increment(ref _spamSenderVersion);
        Volatile.Write(ref _spamSenderAddresses, null);
        Context?.ContentResolver?.NotifyChange(SpamChanges, null);
    }

    public override Bundle? Call(string method, string? arg, Bundle? extras)
    {
        if (method == "prepare_services")
            return null; // The provider was started, so the data services are already available.

        var services = IPlatformApplication.Current?.Services;
        var sms = services?.GetService<ISmsService>();
        if (method is "native_conversation" or "native_draft" or "native_send" or "native_message_read" or "native_codes")
        {
            if (sms is null || services is null || extras is null)
                return null;
            try
            {
                return CallConversation(method, extras, sms, services.GetRequiredService<IDraftStore>());
            }
            catch (Exception failure)
            {
                global::Android.Util.Log.Warn("GheychiInbox", $"Native conversation unavailable: {failure.GetType().Name}");
                return null;
            }
        }

        if (method is "native_spam_page" or "native_spam_item" or "native_spam_action" or "native_thread_spam" or "native_thread_spam_read")
        {
            if (services is null || extras is null)
                return null;
            try
            {
                return CallSpamAsync(services, method, extras).GetAwaiter().GetResult();
            }
            catch (Exception failure)
            {
                global::Android.Util.Log.Warn("GheychiInbox", $"Spam unavailable: {failure.GetType().Name}");
                return null;
            }
        }

        if (method != "prepare_ui")
            return base.Call(method, arg, extras);

        // An in-package call from the inbox process. No data is exchanged.
        if (Interlocked.Exchange(ref _preparingUi, 1) == 0)
        {
            using var handler = new Handler(Looper.MainLooper!);
            handler.Post(() =>
            {
                try
                {
                    AndroidApp.EnsureUi();
                    Ui.MainView.PreparePages();
                    global::Android.Util.Log.Info("GheychiNavigation", "Workspace prepared");
                }
                catch (Exception failure)
                {
                    Volatile.Write(ref _preparingUi, 0);
                    global::Android.Util.Log.Warn("GheychiNavigation", $"Workspace preparation failed: {failure.GetType().Name}");
                }
            });
        }

        return null;
    }

    private async Task<Bundle?> CallSpamAsync(IServiceProvider services, string method, Bundle request)
    {
        var repository = services.GetRequiredService<ISpamMessageRepository>();
        var scans = services.GetRequiredService<ISpamScanStore>();
        var settings = services.GetRequiredService<ISpamSettings>();
        var cutoff = DateTime.Now.AddDays(-settings.RetentionDays);

        if (method is "native_thread_spam" or "native_thread_spam_read")
        {
            var sender = request.GetString("address") ?? "";
            var key = PhoneNumberNormalizer.ToLookupKey(sender);
            var senderResult = new Bundle();
            if (key.Length == 0 || ProtectedSmsSender.Matches(sender))
                return senderResult;

            var version = Volatile.Read(ref _spamSenderVersion);
            var addresses = Volatile.Read(ref _spamSenderAddresses);
            if (addresses is null)
            {
                addresses = await repository.GetSenderAddressesAsync().ConfigureAwait(false);
                if (Volatile.Read(ref _spamSenderVersion) == version)
                    Volatile.Write(ref _spamSenderAddresses, addresses);
            }
            var candidates = addresses.Where(address => string.Equals(
                    key, PhoneNumberNormalizer.ToLookupKey(address), StringComparison.OrdinalIgnoreCase)
                    && !ProtectedSmsSender.Matches(address))
                .Append(sender).Distinct(StringComparer.OrdinalIgnoreCase).ToList();

            if (method == "native_thread_spam_read")
            {
                var requested = request.GetLongArray("ids");
                if (requested is null || requested.Length is 0 or > 30)
                    return senderResult;
                var confirmed = new List<long>(requested.Length);
                foreach (var requestedId in requested)
                {
                    var message = await repository.GetByIdAsync(requestedId).ConfigureAwait(false);
                    if (message is { Unread: true } && candidates.Contains(message.Address, StringComparer.OrdinalIgnoreCase)
                        && !ProtectedSmsSender.Matches(message.Address))
                        confirmed.Add(requestedId);
                }
                if (confirmed.Count > 0)
                {
                    await repository.MarkReadAsync(confirmed).ConfigureAwait(false);
                    Context?.ContentResolver?.NotifyChange(SpamChanges, null);
                }
                return senderResult;
            }

            // Initializes the history-scan table without loading message bodies.
            await scans.GetAppliedAsync().ConfigureAwait(false);
            var (unread, rows) = await repository.GetSenderAsync(candidates, cutoff, request.GetBoolean("include"),
                request.GetLong("before", long.MaxValue), request.GetLong("id", long.MaxValue), 31).ConfigureAwait(false);
            senderResult.PutInt("unread", unread);
            senderResult.PutParcelableArray("rows", rows.Take(30).Select(message => (IParcelable)PackSpam(message, preview: false)).ToArray());
            if (rows.Count > 30)
            {
                senderResult.PutLong("before", new DateTimeOffset(rows[29].Timestamp).ToUnixTimeMilliseconds());
                senderResult.PutLong("id", rows[29].Id);
            }
            return senderResult;
        }

        if (method == "native_spam_page")
        {
            // This also initializes the scan table on first use. The bounded message query
            // includes individual messages from applied scans and uses the same expiry rules.
            var applied = await scans.GetAppliedAsync().ConfigureAwait(false);
            if (request.GetBoolean("opened") && Context is { } context)
            {
                SpamDigestNotifier.MarkSeen(context);
                _ = ExpireSpamAsync(repository, scans, applied, cutoff);
            }
            var before = request.GetLong("before", long.MaxValue);
            var beforeId = request.GetLong("id", long.MaxValue);
            var rows = await repository.GetPageAsync(cutoff, before, beforeId, 31).ConfigureAwait(false);
            var page = new Bundle();
            page.PutParcelableArray("rows", rows.Take(30).Where(message => !ProtectedSmsSender.Matches(message.Address))
                .Select(message => (IParcelable)PackSpam(message, preview: true)).ToArray());
            if (rows.Count > 30)
            {
                page.PutLong("before", new DateTimeOffset(rows[29].Timestamp).ToUnixTimeMilliseconds());
                page.PutLong("id", rows[29].Id);
            }
            return page;
        }

        var id = request.GetLong("id");
        var item = id > 0 ? await repository.GetByIdAsync(id).ConfigureAwait(false) : null;
        if (item is null || ProtectedSmsSender.Matches(item.Address))
            return null;
        if (item.ScanId == 0 ? item.Timestamp < cutoff
            : !(await scans.GetAppliedAsync().ConfigureAwait(false)).Any(scan => scan.Id == item.ScanId && scan.AppliedAt >= cutoff))
            return null;
        if (method == "native_spam_item")
            return PackSpam(item, preview: false);

        var result = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        MainThread.BeginInvokeOnMainThread(async () =>
        {
            try
            {
                var completed = await services.GetRequiredService<SpamViewModel>()
                    .ActOnNativeItemAsync(item, request.GetBoolean("restore"), request.GetBoolean("trust"));
                result.TrySetResult(completed);
            }
            catch (Exception failure)
            {
                result.TrySetException(failure);
            }
        });
        var changed = await result.Task.ConfigureAwait(false);
        if (changed)
            Context?.ContentResolver?.NotifyChange(SpamChanges, null);
        var response = new Bundle();
        response.PutBoolean("changed", changed);
        return response;
    }

    private static async Task ExpireSpamAsync(ISpamMessageRepository repository, ISpamScanStore scans,
        IReadOnlyList<SpamScanRecord> applied, DateTime cutoff)
    {
        try
        {
            await repository.DeleteOlderThanAsync(cutoff).ConfigureAwait(false);
            var staleScans = applied.Where(scan => scan.AppliedAt < cutoff).Select(scan => scan.Id).ToList();
            if (staleScans.Count > 0 && await repository.DeleteScansAsync(staleScans).ConfigureAwait(false))
                await scans.DeleteAsync(staleScans).ConfigureAwait(false);
        }
        catch (Exception failure)
        {
            global::Android.Util.Log.Warn("GheychiInbox", $"Spam expiration unavailable: {failure.GetType().Name}");
        }
    }

    private static Bundle PackSpam(SpamMessage message, bool preview)
    {
        var item = new Bundle();
        item.PutLong("id", message.Id);
        item.PutBoolean("unread", message.Unread);
        item.PutInt("subscription", message.SubId);
        item.PutLong("time", new DateTimeOffset(message.Timestamp).ToUnixTimeMilliseconds());
        item.PutString("sender", PhoneNumberNormalizer.FormatDisplay(message.Address));
        var length = Math.Min(message.Body.Length, preview ? 300 : 8000);
        if (length > 0 && length < message.Body.Length && char.IsHighSurrogate(message.Body[length - 1]))
            length--;
        item.PutString("body", message.Body[..length]);
        if (!preview && OtpDetector.Find(message.Body) is { } code)
            item.PutString("code", code.Code);
        return item;
    }

    private Bundle ReadSims()
    {
        var result = new Bundle();
        if (Context is not { } context)
            return result;

        if (context.CheckSelfPermission(global::Android.Manifest.Permission.ReadPhoneState) != global::Android.Content.PM.Permission.Granted)
        {
            result.PutBoolean("sim_permission", true);
            return result;
        }

        if (context.GetSystemService(Context.TelephonySubscriptionService) is not global::Android.Telephony.SubscriptionManager manager)
            return result;

        var sims = manager.ActiveSubscriptionInfoList?.Where(sim => sim.SubscriptionId > 0 && sim.SimSlotIndex >= 0)
            .OrderBy(sim => sim.SimSlotIndex).ToArray();
        if (sims is { Length: > 0 })
        {
            result.PutIntArray("ids", sims.Select(sim => sim.SubscriptionId).ToArray());
            result.PutIntArray("slots", sims.Select(sim => sim.SimSlotIndex + 1).ToArray());
            result.PutStringArray("carriers", sims.Select(sim => sim.DisplayName ?? "").ToArray());
            var preferred = Services.AppPreferences.DefaultSubId;
            if (sims.Any(sim => sim.SubscriptionId == preferred))
                result.PutInt("default", preferred);
        }
        return result;
    }

    private Bundle? CallConversation(string method, Bundle request, ISmsService sms, IDraftStore drafts)
    {
        var thread = request.GetLong("thread");
        if (method == "native_message_read")
        {
            var throughId = request.GetLong("through");
            if (thread > 0 && throughId > 0 && Context is { } readContext)
                AndroidSmsService.MarkThreadRead(readContext, thread, throughId, request.GetBoolean("dismiss"));
            return new Bundle();
        }

        if (method == "native_codes")
        {
            var result = new Bundle();
            var ids = request.GetLongArray("ids");
            var bodies = request.GetStringArray("bodies");
            if (ids is not null && bodies is not null && ids.Length == bodies.Length && ids.Length <= 12)
            {
                for (var i = 0; i < bodies.Length; i++)
                    if (OtpDetector.Find(bodies[i]) is { } match)
                        result.PutString(ids[i].ToString(System.Globalization.CultureInfo.InvariantCulture), match.Code);
            }
            return result;
        }

        var address = PhoneNumberNormalizer.ToSendAddress(request.GetString("address") ?? "");
        var digits = address.AsSpan(address.StartsWith('+') ? 1 : 0);
        var canSend = digits.Length is > 0 and <= 30 && digits.IndexOfAnyExceptInRange('0', '9') < 0;
        if (thread <= 0 && canSend)
            thread = sms.GetOrCreateThreadIdAsync(address).GetAwaiter().GetResult();

        var subscription = request.GetInt("subscription");
        if (method == "native_conversation")
        {
            var state = ReadSims();
            state.PutLong("thread", thread);
            var draft = thread > 0 ? drafts.Get(thread) : null;
            state.PutString("draft", draft?.Text ?? "");
            state.PutInt("draft_subscription", draft?.SubId ?? 0);
            state.PutBoolean("explicit_subscription", draft?.UseDraftSim == true);
            return state;
        }

        var message = request.GetString("text") ?? "";
        if (!canSend || thread <= 0 || message.Length > 8000)
            return null;

        if (string.IsNullOrWhiteSpace(message))
        {
            if (method == "native_draft")
                drafts.Remove(thread);
            return null;
        }

        drafts.Save(new MessageDraft(thread, address, request.GetString("name") ?? address,
            subscription, message, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())
        {
            UseDraftSim = request.GetBoolean("explicit_subscription")
        });
        if (method == "native_draft")
            return null;

        if (Context is not { } context
            || global::Android.Provider.Telephony.Sms.GetDefaultSmsPackage(context) != context.PackageName)
            return null;

        if (subscription > 0 && !(ReadSims().GetIntArray("ids")?.Contains(subscription) ?? false))
        {
            var unavailable = new Bundle();
            unavailable.PutBoolean("sim_unavailable", true);
            return unavailable;
        }

        var id = sms.QueueOutgoingAsync(address, message, subscription, thread).GetAwaiter().GetResult();
        var outcome = id > 0
            ? sms.SendSmsAsync(address, message, subscription, id, waitForRadio: false, requireSubscription: subscription > 0).GetAwaiter().GetResult()
            : SmsSendResult.Failed;
        var accepted = outcome is SmsSendResult.Sent or SmsSendResult.Pending;
        if (accepted && drafts.Get(thread)?.Text == message)
            drafts.Remove(thread);

        var sent = new Bundle();
        sent.PutBoolean("accepted", accepted);
        sent.PutLong("thread", thread);
        return sent;
    }

    public override ICursor? Query(Uri uri, string[]? projection, string? selection, string[]? selectionArgs, string? sortOrder) =>
        throw new NotSupportedException();

    public override string? GetType(Uri uri) => throw new NotSupportedException();
    public override Uri? Insert(Uri uri, ContentValues? values) => throw new NotSupportedException();
    public override int Delete(Uri uri, string? selection, string[]? selectionArgs) => throw new NotSupportedException();
    public override int Update(Uri uri, ContentValues? values, string? selection, string[]? selectionArgs) => throw new NotSupportedException();
}
#endif
