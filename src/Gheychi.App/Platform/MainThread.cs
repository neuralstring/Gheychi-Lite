#if NATIVE_INBOX
using Android.OS;
#else
using Avalonia.Threading;
#endif

namespace Gheychi.App;

public static class MainThread
{
#if NATIVE_INBOX
    private static readonly Handler MainHandler = new(Looper.MainLooper!);

    public static bool IsMainThread => Looper.MainLooper!.IsCurrentThread;

    public static void BeginInvokeOnMainThread(Action action) => MainHandler.Post(action);

    public static Task InvokeOnMainThreadAsync(Action action) =>
        Enqueue(() =>
        {
            action();
            return Task.FromResult(true);
        });

    public static Task<T> InvokeOnMainThreadAsync<T>(Func<T> func) =>
        Enqueue(() => Task.FromResult(func()));

    public static Task InvokeOnMainThreadAsync(Func<Task> func) =>
        Enqueue(async () =>
        {
            await func();
            return true;
        });

    public static Task<T> InvokeOnMainThreadAsync<T>(Func<Task<T>> func) => Enqueue(func);

    private static Task<T> Enqueue<T>(Func<Task<T>> func)
    {
        if (IsMainThread)
            return func();

        var completion = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        MainHandler.Post(async () =>
        {
            try
            {
                completion.SetResult(await func());
            }
            catch (System.OperationCanceledException ex)
            {
                completion.SetCanceled(ex.CancellationToken);
            }
            catch (Exception ex)
            {
                completion.SetException(ex);
            }
        });
        return completion.Task;
    }
#else
    public static bool IsMainThread => Dispatcher.UIThread.CheckAccess();

    /// <summary>Always queued, even on the UI thread: callers rely on the current call stack having unwound first.</summary>
    public static void BeginInvokeOnMainThread(Action action) => Dispatcher.UIThread.Post(action);

    public static Task InvokeOnMainThreadAsync(Action action) =>
        Dispatcher.UIThread.CheckAccess() ? RunInline(action) : Dispatcher.UIThread.InvokeAsync(action).GetTask();

    public static Task<T> InvokeOnMainThreadAsync<T>(Func<T> func) =>
        Dispatcher.UIThread.CheckAccess() ? Task.FromResult(func()) : Dispatcher.UIThread.InvokeAsync(func).GetTask();

    public static Task InvokeOnMainThreadAsync(Func<Task> func) =>
        Dispatcher.UIThread.CheckAccess() ? func() : Dispatcher.UIThread.InvokeAsync(func);

    public static Task<T> InvokeOnMainThreadAsync<T>(Func<Task<T>> func) =>
        Dispatcher.UIThread.CheckAccess() ? func() : Dispatcher.UIThread.InvokeAsync(func);

    private static Task RunInline(Action action)
    {
        action();
        return Task.CompletedTask;
    }
#endif
}
