# Gheychi Lite

[فارسی](README.md) · [Download](https://github.com/neuralstring/Gheychi-Lite/releases/latest) · [Privacy](PRIVACY.md)

<a href="https://0rwx.com/">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://0rwx.com/static/AI-W-dark.svg">
    <img src="https://0rwx.com/static/AI-W-light.svg" alt="AI:W" width="64" height="64">
  </picture>
</a>

Gheychi Lite is an open-source SMS app for **Android 6.0 and newer**, based on Gheychi. On an older phone we tested, the original app took several seconds just to show the inbox. We wanted to keep using that phone and get to a text or sign-in code without the wait.

We rebuilt the inbox and the screens you use every day with Android's built-in controls. You can open a conversation, search, write a message, or check **Spam** in the lightweight interface. Tap **Full UI** when you need to schedule a text or change the spam settings.

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/images/startup-comparison-en.png">
  <img src="docs/images/startup-comparison-en.gif" alt="Median time to open the inbox on the same phone. Gheychi took 5.26 seconds. Gheychi Lite took 0.39 seconds.">
</picture>

On one Galaxy J7 running Android 6.0.1, we timed five launches with Gheychi's original inbox and ten with Lite's rebuilt inbox. We stopped the app with `ADB` before each launch. The chart shows the median time for each test build from before `1.0.0`. [Replay animation](docs/images/startup-comparison-en.gif?raw=true)

## Download and install

1. Pick an APK on the [downloads page](https://github.com/neuralstring/Gheychi-Lite/releases/latest). For 32-bit ARM phones, choose `armeabi-v7a`. For 64-bit ARM phones, choose `arm64-v8a`. If you're unsure about an older ARM phone, try `armeabi-v7a` first.
2. Install the APK, then open **Gheychi Lite** and choose it as your default SMS app.
3. To update, download the new APK from the same page and install it over your current copy to keep your settings and drafts.

You can keep both Gheychi and Gheychi Lite on your phone. They read the same Android SMS history, and you can pick one as the default. Each app keeps its own settings, drafts, and messages moved to Spam or Trash. Before uninstalling either app, move any messages you want to keep back to the inbox.

## Everyday use

Tap a text notification to open that conversation. Use **Copy code** when a message contains a verification code the app recognizes. Chats show which SIM sent or received each message. For a reply, the app selects the SIM that received the latest message in the conversation. You can change it before sending.

Solar Hijri and Gregorian dates appear together. In long conversations, tap **Older messages** to load the previous batch. We also fixed notification handling on Android 6 and a bug that could leave a sent message marked as pending.

## Spam filtering

Gheychi Lite checks texts on your phone. The app skips the spam model for some messages with recognizable discount codes. It can still filter offers tied to installment payments or buy-now-pay-later plans. If a message lands in Spam by mistake, you can restore it. [Public spam model](https://github.com/MahdiyarGHD/sms-spam-dataset) · [Privacy](PRIVACY.md)

## Build from source

Install the [.NET 10 SDK](https://dotnet.microsoft.com/download/dotnet/10.0), the Android workload, the Android SDK, and JDK 17.

```sh
dotnet workload install android
dotnet build src/Gheychi.App -c Release -r android-arm -p:AndroidPackageFormats=apk
dotnet test tests/Gheychi.Core.Tests -c Release
dotnet test tests/Gheychi.Infrastructure.Tests -c Release
```

For a 64-bit ARM build, use `android-arm64` in place of `android-arm`. The first build downloads version 9 of the public spam model and verifies its SHA-256 checksum. Local APKs use a development signing key. The APKs on the download page use the Gheychi Lite release key.

Full UI uses [Avalonia 12.1.3](https://github.com/AvaloniaUI/Avalonia/tree/8eeda4f6f546165b3f72e63c9f42247abb306905) with a [patch for Android 6](build/Android6/Avalonia-12.1.3-Android6.patch).

## Original project and license

Gheychi Lite is a fork of [Gheychi by MahdiyarGHD](https://github.com/MahdiyarGHD/GheychiApp), copyright © 2026 MahdiyarGHD. NeuralString publishes Gheychi Lite under the [GNU General Public License v3.0](LICENSE).
