using Android.App;
using Android.Content;
using Android.Content.PM;
using Android.OS;
using Android.Runtime;
using Android.Speech;
using Android.Views;
using AndroidX.Core.View;
using Avalonia.Android;
using Gheychi.App.Platforms.Android.Notifications;

namespace Gheychi.App;

[Activity(
    // A fixed name, because the launcher aliases in AndroidManifest.xml point at it. The launcher entry itself is the
    // alias, so MainLauncher is off: otherwise both icons would show.
    Name = "com.neuralstring.gheychilite.MainActivity",
    Exported = false,
    Label = "@string/app_name",
#if NATIVE_INBOX
    Theme = "@style/Gheychi.Content",
#else
    Theme = "@style/Gheychi.Splash",
#endif
#if NATIVE_INBOX
    LaunchMode = LaunchMode.SingleTop,
#else
    LaunchMode = LaunchMode.SingleTask,
#endif
    WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.ScreenSize | ConfigChanges.Orientation | ConfigChanges.UiMode | ConfigChanges.ScreenLayout | ConfigChanges.SmallestScreenSize | ConfigChanges.Density | ConfigChanges.Keyboard | ConfigChanges.KeyboardHidden | ConfigChanges.LayoutDirection)]
#if NATIVE_INBOX
public class MainActivity : AvaloniaActivity
#else
public class MainActivity : AvaloniaMainActivity
#endif
{
    public const int VoiceSearchRequestCode = 7301;
    public const int DefaultSmsRequestCode = 7302;

    /// <summary>Raised whenever the app comes back to the front, e.g. from a system prompt such as the default-SMS-app dialog.</summary>
    public static event Action? Resumed;

    /// <summary>Raised with the recognised text, or null when the user cancelled / nothing was heard.</summary>
    public static event Action<string?>? VoiceSearchCompleted;

    // Once per process: let background work begin after the first inbox frame or the startup deadline.
    private static readonly TaskCompletionSource FirstFrameShown = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public static Task FirstFrame => FirstFrameShown.Task;

#if NATIVE_INBOX
    private const string DestinationExtra = "com.neuralstring.gheychilite.INBOX_DESTINATION";
    private const string InboxExtra = "return_to_native_inbox";
    private string? _destination;
    private bool _returnToInbox;
    private Action? _onWindowFocused;

    private Intent? ForwardedNotification(Intent? source)
    {
        if (source is null)
            return null;
        var spam = source.GetBooleanExtra(NotificationIds.ExtraOpenSpamTab, false);
        var thread = source.GetLongExtra(NotificationIds.ExtraThreadId, 0);
        if (!spam && thread <= 0)
            return null;

        // An alert posted before the upgrade may still target this activity.
        var target = MessageNotifier.CreateNotificationIntent(this);
        target.PutExtra(NotificationIds.ExtraOpenSpamTab, spam);
        target.PutExtra(NotificationIds.ExtraThreadId, thread);
        target.PutExtra(NotificationIds.ExtraAddress, source.GetStringExtra(NotificationIds.ExtraAddress));
        target.PutExtra(NotificationIds.ExtraName, source.GetStringExtra(NotificationIds.ExtraName));
        return target;
    }

    private void RecordDestination(Intent? intent)
    {
        _destination = intent?.GetStringExtra(DestinationExtra);
        if (_destination is not null)
        {
            intent!.RemoveExtra(DestinationExtra);
            _returnToInbox = _destination is "chat" or "search" or "recipient";
            if (_destination == "recipient" && intent.GetStringExtra("com.neuralstring.gheychilite.ADDRESS") is { Length: > 0 } address)
            {
                var subId = intent.GetIntExtra("com.neuralstring.gheychilite.SUB_ID", 0);
                intent.RemoveExtra("com.neuralstring.gheychilite.ADDRESS");
                intent.RemoveExtra("com.neuralstring.gheychilite.SUB_ID");
                ExternalSendRequests.Queue(new ExternalSendRequest(address, null, subId));
            }
        }
    }

    internal void AfterWindowFocus(Action action)
    {
        if (HasWindowFocus)
            Window?.DecorView?.Post(action);
        else
            _onWindowFocused = action;
    }

    public override void OnWindowFocusChanged(bool hasFocus)
    {
        base.OnWindowFocusChanged(hasFocus);
        if (hasFocus && _onWindowFocused is { } action)
        {
            _onWindowFocused = null;
            Window?.DecorView?.Post(action);
        }
    }

    internal bool ReturnToNativeInbox()
    {
        if (!_returnToInbox || IsTaskRoot)
            return false;

        // The original launcher activity is already below this one. Finishing only the temporary
        // screen restores it with its list position and keeps a single activity for the fast inbox.
        Finish();
        if (!OperatingSystem.IsAndroidVersionAtLeast(34))
            OverridePendingTransition(0, 0);
        return true;
    }

    internal bool BackFromInbox() => ReturnToNativeInbox() || MoveTaskToBack(true);

    protected override void OnSaveInstanceState(Bundle outState)
    {
        outState.PutBoolean(InboxExtra, _returnToInbox);
        base.OnSaveInstanceState(outState);
    }
#endif

    // Public SMS intents and notifications return to the one Gheychi task, even when another app opened them.
    internal static Intent CreateLaunchIntent(Context context)
    {
        var intent = new Intent(context, typeof(MainActivity));
        // The compose relay can temporarily sit above this activity. Clear the relay and deliver the
        // request to the existing instance so its full or temporary inbox mode stays intact.
        intent.AddFlags(ActivityFlags.NewTask | ActivityFlags.ClearTop | ActivityFlags.SingleTop);
        return intent;
    }

    protected override void OnCreate(Bundle? savedInstanceState)
    {
        Services.StartupTiming.Mark("activity.oncreate");
#if NATIVE_INBOX
        using (var notification = ForwardedNotification(Intent))
        {
            if (notification is not null)
            {
                AndroidApp.EnsureUi();
                base.OnCreate(savedInstanceState);
                StartActivity(notification);
                Finish();
                return;
            }
        }
#endif
        // The first view is built during base.OnCreate, and has to know a notified chat is coming.
        ChatLaunchRequests.FromIntent(Intent);
        SpamTabRequests.FromIntent(Intent);
#if SELF_UPDATE
        AboutScreenRequests.FromIntent(Intent);
#endif
        Platform.CurrentActivity = this;
#if NATIVE_INBOX
        _returnToInbox = savedInstanceState?.GetBoolean(InboxExtra) == true;
        RecordDestination(Intent);
        AndroidApp.EnsureUi();
#endif
        base.OnCreate(savedInstanceState);
#if NATIVE_INBOX
        Content = new Ui.MainView(_destination);
#endif
        // After MainView's constructor Avalonia still builds its view, attaches the tree and styles it, all in here.
        Services.StartupTiming.Mark("activity.created");
        Services.StartupTiming.MarkGc("activity.created");
        ApplySystemBarIcons();
        _ = TrackFirstFrameAsync();
    }

    // The window can draw as soon as Android is ready. Bound the wait for background work if its surface goes away.
    private static readonly TimeSpan FirstFrameWait = TimeSpan.FromSeconds(3);

    private async Task TrackFirstFrameAsync()
    {
        try
        {
            if (Window?.DecorView is { } decor)
            {
                using var timeout = new CancellationTokenSource(FirstFrameWait);
                // Android can lay out and display the window while Avalonia prepares the inbox surface.
                if (await WaitForFirstFrameAsync(decor, timeout.Token) && ReferenceEquals(this, Platform.CurrentActivity))
                    ReportFullyDrawn();
            }
        }
        catch (System.OperationCanceledException)
        {
        }
        finally
        {
            if (ReferenceEquals(this, Platform.CurrentActivity))
                UseAppBackground();

            Services.StartupTiming.Mark("launch.finished");
            Services.StartupTiming.MarkGc("launch.finished");
            Services.StartupTiming.Finish();
            FirstFrameShown.TrySetResult();
        }
    }

    private static async Task<bool> WaitForFirstFrameAsync(View root, CancellationToken cancellationToken)
    {
        // The surface is created on the window's first layout, before its first draw.
        SurfaceView? surface = null;
        while ((surface ??= FindSurfaceView(root))?.Holder?.Surface?.IsValid != true)
            await Task.Delay(16, cancellationToken);

        Services.StartupTiming.Mark("surface.valid");
        if (Ui.MainView.Current is not { } view
            || Avalonia.Rendering.Composition.ElementComposition.GetElementVisual(view)?.Compositor is not { } compositor)
            return false;

        await view.InboxPainted.WaitAsync(cancellationToken);
        Services.StartupTiming.Mark("inbox.wait.done");

        // The surface becomes valid before its first buffer arrives.
        await compositor.RequestCompositionBatchCommitAsync().Rendered.WaitAsync(cancellationToken);
        Services.StartupTiming.Mark("inbox.rendered");
        return true;
    }

    private static SurfaceView? FindSurfaceView(View view)
    {
        if (view is SurfaceView surface)
            return surface;

        if (view is ViewGroup group)
        {
            for (var i = 0; i < group.ChildCount; i++)
            {
                if (group.GetChildAt(i) is { } child && FindSurfaceView(child) is { } found)
                    return found;
            }
        }

        return null;
    }

    /// <summary>
    /// Replaces the splash behind the app with the app's own background. The window shows through wherever the app has
    /// not drawn yet: the keyboard's place while it slides up was the splash's colour, a white flash.
    /// </summary>
    private void UseAppBackground() =>
        Window?.SetBackgroundDrawable(
            new Android.Graphics.Drawables.ColorDrawable(global::Android.Graphics.Color.ParseColor(ThemeState.IsDark ? "#121212" : "#F1F3F4")));

    // The bars are drawn over the app's own background, so their icons follow the theme in use.
    private void ApplySystemBarIcons()
    {
        if (Window is not { DecorView: { } decor } window)
            return;

        var controller = WindowCompat.GetInsetsController(window, decor);
        controller.AppearanceLightStatusBars = !ThemeState.IsDark;
        controller.AppearanceLightNavigationBars = !ThemeState.IsDark;
    }

    protected override void OnNewIntent(Intent? intent)
    {
        base.OnNewIntent(intent);
#if NATIVE_INBOX
        using (var notification = ForwardedNotification(intent))
        {
            if (notification is not null)
            {
                StartActivity(notification);
                Finish();
                return;
            }
        }
#endif
        ChatLaunchRequests.FromIntent(intent);
        SpamTabRequests.FromIntent(intent);
#if SELF_UPDATE
        AboutScreenRequests.FromIntent(intent);
#endif
#if NATIVE_INBOX
        RecordDestination(intent);
#endif
    }

    protected override void OnResume()
    {
        Services.StartupTiming.Mark("activity.resume");
        base.OnResume();
        Platform.CurrentActivity = this;
        ChatPresence.AppVisibilityChanged(true);
        ViewModels.ChatViewModel.MarkActiveThreadSeen();
        ChatLaunchRequests.RaiseIfPending();
        SpamTabRequests.RaiseIfPending();
        ExternalSendRequests.RaiseIfPending();
#if NATIVE_INBOX
        if (_destination is { } destination)
        {
            _destination = null;
            if (destination == "search" && Ui.MainView.Current is { } view)
                _ = view.OpenInboxSearchAsync();
        }
#endif
        Resumed?.Invoke();
        Services.StartupTiming.Mark("activity.resumed");
    }

    protected override void OnPause()
    {
        ViewModels.ChatViewModel.FlushActiveDraft();
        ChatPresence.AppVisibilityChanged(false);
        base.OnPause();
    }

    protected override void OnDestroy()
    {
        if (ReferenceEquals(Platform.CurrentActivity, this))
            Platform.CurrentActivity = null;
        base.OnDestroy();
    }

    public override void OnRequestPermissionsResult(int requestCode, string[] permissions, [GeneratedEnum] Permission[] grantResults)
    {
        base.OnRequestPermissionsResult(requestCode, permissions, grantResults);
        Permissions.OnRequestPermissionsResult(requestCode);
    }

    protected override void OnActivityResult(int requestCode, Result resultCode, Intent? data)
    {
        base.OnActivityResult(requestCode, resultCode, data);

        if (requestCode != VoiceSearchRequestCode)
            return;

        string? text = null;
        if (resultCode == Result.Ok)
            text = data?.GetStringArrayListExtra(RecognizerIntent.ExtraResults)?.FirstOrDefault();

        VoiceSearchCompleted?.Invoke(text);
    }
}
