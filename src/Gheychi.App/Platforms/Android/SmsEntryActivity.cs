using Android.App;
using Android.Content;
using Android.OS;
using Gheychi.App.Platforms.Android.Notifications;

namespace Gheychi.App;

// The system and other apps can request a compose action. They cannot pass private notification
// or native inbox extras to MainActivity.
[Activity(Name = "com.neuralstring.gheychilite.SmsEntryActivity", Exported = true,
    Theme = "@android:style/Theme.NoDisplay", NoHistory = true)]
[IntentFilter(
    [Intent.ActionSendto, Intent.ActionView],
    Categories = [Intent.CategoryDefault, Intent.CategoryBrowsable],
    DataSchemes = ["sms", "smsto", "mms", "mmsto"])]
[IntentFilter(
    [Intent.ActionSend],
    Categories = [Intent.CategoryDefault],
    DataMimeType = "text/plain")]
public sealed class SmsEntryActivity : Activity
{
    protected override void OnCreate(Bundle? savedInstanceState)
    {
        base.OnCreate(savedInstanceState);
        if (Intent?.Action == Intent.ActionMain)
        {
            OpenMain();
        }
        else if (Intent?.Action is Intent.ActionSendto or Intent.ActionView or Intent.ActionSend)
        {
            try
            {
                ExternalSendRequests.FromIntent(Intent);
                OpenMain();
            }
            catch (BadParcelableException)
            {
                // Invalid external extras do not affect the existing app task.
            }
        }

        Finish();
    }

    private void OpenMain() => StartActivity(MainActivity.CreateLaunchIntent(this));
}
