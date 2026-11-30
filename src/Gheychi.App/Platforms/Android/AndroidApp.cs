using Android.App;
using Android.Runtime;
using Avalonia;
using Avalonia.Android;
using Avalonia.Media;
using Gheychi.App.Localization;
using Gheychi.App.Platforms.Android;
using Gheychi.App.Platforms.Android.Notifications;

namespace Gheychi.App;

#if NATIVE_INBOX
public static class AndroidApp
{
    private static bool _uiReady;

    internal static void EnsureUi()
    {
        if (_uiReady)
            return;

        // Bind Avalonia's dispatcher on the Android main thread before any graphics warm-up workers run.
        Avalonia.Threading.Dispatcher.UIThread.VerifyAccess();
        WarmUpNativeGraphics();
        CustomizeBuilder(AppBuilder.Configure<App>().UseAndroid()).SetupWithoutStarting();
        Services.StartupTiming.Mark("avalonia.setup");
        _ = Task.Run(WarmUpInboxServices);
        _uiReady = true;
    }
#else
[Application]
public class AndroidApp : AvaloniaAndroidApplication<App>
{
    protected AndroidApp(IntPtr javaReference, JniHandleOwnership transfer)
        : base(javaReference, transfer)
    {
    }

    protected override AppBuilder CustomizeAppBuilder(AppBuilder builder) =>
        CustomizeBuilder(base.CustomizeAppBuilder(builder));
#endif

    private static AppBuilder CustomizeBuilder(AppBuilder builder)
    {
        builder = Ui.TextLineFixes.Register(builder);

        var fallbacks = new List<FontFallback>();
        if (AppFonts.PersianLetters is { } persian)
            fallbacks.Add(persian);
        if (SystemEmoji.Fallbacks is { } emoji)
        {
            fallbacks.AddRange(emoji);
            builder = builder.AfterSetup(setUp =>
            {
                // Made here first: FontManager.Current creates and registers itself without a lock, and the worker
                // below racing the UI thread for it could lose the emoji collection.
                _ = FontManager.Current;
                _ = Task.Run(SystemEmoji.Register);
            });
        }

        return fallbacks.Count > 0 ? builder.With(new FontManagerOptions { FontFallbacks = fallbacks.ToArray() }) : builder;
    }

#if !NATIVE_INBOX
    public override void OnCreate()
    {
        Services.StartupTiming.Mark("app.oncreate");
        WarmUpNativeGraphics();
        InitializeServices();
        base.OnCreate();
        Services.StartupTiming.Mark("avalonia.setup");
        _ = Task.Run(WarmUpInboxServices);
    }
#endif

    // The native inbox has its own process. These services are initialized in the managed process, including when
    // Android starts it for an SMS receiver, without creating the full Avalonia interface.
    internal static void InitializeServices()
    {
        CultureService.ApplyCulture();
        ThemeState.Resolve();
        // The system's dialogs (delete confirms, pickers) and the launch window follow the app's theme choice, not the phone's.
        ThemeState.ApplyToSystem(Services.AppPreferences.Theme);
        IPlatformApplication.Current = new PlatformApplication(AppServices.Build());
        Services.StartupTiming.Mark("services");
        _ = ScheduleAlarmsAsync();
    }

    // Native set-up Avalonia's setup otherwise does on the UI thread: loading Skia and its Android font manager (which
    // reads fonts.xml and opens every system font), HarfBuzz, and the GPU driver behind the EGL display. Started first,
    // on workers, it overlaps the services; the UI thread then finds it done. Through the same entry points Avalonia
    // uses (SKFontManager.Default, eglInitialize on the default display, which a second caller gets at once), and the
    // display is never terminated.
    private static void WarmUpNativeGraphics()
    {
        _ = Task.Run(() =>
        {
            Services.StartupTiming.Mark("warm.skia.start");
            _ = SkiaSharp.SKFontManager.Default;
            using (new HarfBuzzSharp.Buffer())
            {
            }
            Services.StartupTiming.Mark("warm.skia.end");
        });
        _ = Task.Run(() =>
        {
            Services.StartupTiming.Mark("warm.egl.start");
            var display = global::Android.Opengl.EGL14.EglGetDisplay(global::Android.Opengl.EGL14.EglDefaultDisplay);
            var ok = display is not null && global::Android.Opengl.EGL14.EglInitialize(display, new int[1], 0, new int[1], 0);
            Services.StartupTiming.Mark(ok ? "warm.egl.end" : "warm.egl.failed");
        });
    }

    // The inbox's services read preferences and JSON, and the first .resx lookup loads the Persian satellite assembly;
    // the UI thread builds the inbox right after this and then only picks them up.
    private static void WarmUpInboxServices()
    {
        try
        {
            if (IPlatformApplication.Current?.Services is not { } services)
                return;

            services.GetService<Gheychi.Core.Services.ISmsService>();
            services.GetService<Gheychi.Core.Services.IDraftStore>();
            services.GetService<Gheychi.Core.Services.IPinStore>();
            services.GetService<Services.PreferencesFolderStore>();
            _ = LocalizationManager.Instance["Chat_Copied"];
            Services.StartupTiming.Mark("warm.inbox.end");
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Warming the inbox services failed: {ex}");
        }
    }

    // The alarm is gone after a force stop, and an app update can leave it unset. Setting them reads the database and
    // talks to the alarm service, which took CPU from the first frame: when the app is being opened (its activity is
    // created right after this) they wait. A process started for a text has no activity and sets them at once.
    private static async Task ScheduleAlarmsAsync()
    {
        await Task.Delay(ActivityCheckDelay).ConfigureAwait(false);
        if (Platform.CurrentActivity is not null)
            await Task.Delay(OpeningDelay).ConfigureAwait(false);

        _ = Task.Run(() => SpamDigestNotifier.Schedule(Platform.AppContext));
        _ = Task.Run(() => Gheychi.App.Platforms.Android.Services.ScheduledSendAlarm.RescheduleAll(Platform.AppContext));
#if SELF_UPDATE
        _ = Task.Run(() => Gheychi.App.Platforms.Android.Services.UpdateCheckJob.Schedule(Platform.AppContext));
#endif
    }

    private static readonly TimeSpan ActivityCheckDelay = TimeSpan.FromMilliseconds(300);
    private static readonly TimeSpan OpeningDelay = TimeSpan.FromSeconds(5);
}
