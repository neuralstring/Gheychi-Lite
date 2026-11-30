# Gheychi Lite

[فارسی](README.md) · [Download](https://github.com/neuralstring/Gheychi-Lite/releases/latest) · [Privacy](PRIVACY.md)

Gheychi Lite is an open-source SMS app for **Android 6.0 (API 23) and newer**. It opens to a lightweight Android inbox and sorts spam on your phone. It's a fork of [Gheychi by MahdiyarGHD](https://github.com/MahdiyarGHD/GheychiApp).

## Install

1. Download a signed APK from [GitHub Releases](https://github.com/neuralstring/Gheychi-Lite/releases/latest). Choose `armeabi-v7a` for a 32-bit ARM phone or `arm64-v8a` for a 64-bit ARM phone. If you're unsure on an older ARM phone, try `armeabi-v7a` first.
2. Open the APK, install it, and select **Gheychi Lite** as Android's default SMS app. You can change the default later in Android settings.
3. For updates, download the newer APK from GitHub Releases and install it over your existing copy.

You can install Lite alongside the original. Android allows one default SMS app at a time. Both apps use Android's SMS history. Each keeps its own settings, drafts, and messages moved to Spam or Trash. Restore any of those messages you want to keep before uninstalling either app.

## What's different

- **Startup and scrolling.** The inbox uses native Android views. It reads the SMS database in the background and reuses inbox rows as you scroll. Chats load older messages in batches. Search, new messages, and Spam open in the same interface. Use **Full UI** for the Avalonia settings and tools, such as scheduled messages and spam settings.
- **Chats and notifications.** Tap a message notification to open its conversation in the lightweight interface. Chats show each message's SIM and use the most recent incoming SIM for replies by default. The conversation's **Spam** button shows its unread spam count. **Copy code** copies a detected verification code and changes to **Copied**.
- **Dates and message status.** The inbox, chats, search, and Spam show Solar Hijri and Gregorian dates together. This fork also fixes send-status updates that could stay pending and notification handling on Android 6.
- **Spam filtering.** Recognizable discount codes can bypass the spam model. Offers tied to installment payments or pay-later services can still be scored. Classification uses the public model from [MahdiyarGHD/sms-spam-dataset](https://github.com/MahdiyarGHD/sms-spam-dataset) and runs on your device.

## Build from source

Install the [.NET 10 SDK](https://dotnet.microsoft.com/download/dotnet/10.0), the Android workload, Android SDK, and JDK 17.

```sh
dotnet workload install android
dotnet build src/Gheychi.App -c Release -r android-arm -p:AndroidPackageFormats=apk
dotnet test tests/Gheychi.Core.Tests -c Release
dotnet test tests/Gheychi.Infrastructure.Tests -c Release
```

Use `-r android-arm64` for 64-bit ARM. The first build downloads the public v9 spam model and checks its SHA-256 checksum. The SDK signs local builds with a development key by default. The published APKs use the Gheychi Lite release key.

The Android 6 build uses [Avalonia 12.1.3](https://github.com/AvaloniaUI/Avalonia/tree/8eeda4f6f546165b3f72e63c9f42247abb306905) with a [compatibility patch](build/Android6/Avalonia-12.1.3-Android6.patch) for Android 6's frame callbacks.

## Credits and license

The original Gheychi is copyright © 2026 MahdiyarGHD. NeuralString publishes Gheychi Lite under the [GNU General Public License v3.0](LICENSE). The Lite changes described above were published on 2026-11-30.
