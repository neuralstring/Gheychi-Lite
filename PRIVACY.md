# Gheychi Lite privacy policy

[فارسی](PRIVACY.fa.md) · [README](README.en.md)

This policy covers the GitHub release of Gheychi Lite (`com.neuralstring.gheychilite`).

## What stays on your phone

- Gheychi Lite reads and writes SMS through Android's message store. It saves settings, drafts, and items moved to Spam or Trash in local app storage. Classification runs on the phone and sends no SMS text to a server.
- If you grant contacts access, the app shows saved names and photos and can use the contact list when deciding whether to filter a sender. It does not upload contacts.
- The release has no accounts, analytics, crash reporting, or spam report submission. It stores spam labels on your phone.

## Internet access

The app can fetch public model information and updates from the [upstream GitHub repository](https://github.com/MahdiyarGHD/sms-spam-dataset) over HTTPS. These requests do not include SMS content or contacts. App updates are downloaded separately from [Gheychi Lite Releases](https://github.com/neuralstring/Gheychi-Lite/releases). Links you choose to open go to your browser. If you use voice search in Full UI, Android hands your audio to its speech recognition service.

## Android permissions

- SMS permissions let Android's default texting app read, send, receive, and organize messages. Android also requires the app to register handlers for picture messages and quick replies to declined calls. Use an app with MMS and call replies if you need those features.
- Phone-state access identifies the active SIMs. Contacts access displays names and photos.
- Notification and vibration permissions support alerts. Alarm and boot permissions support scheduled SMS and spam summaries.

## Keeping and deleting messages

Deleting a message or moving it to Spam can remove it from Android's shared message store. The app’s local database and settings are removed by uninstalling. Restore anything you want to keep from Spam or Trash before uninstalling. In **Full UI → Settings → Privacy & storage**, you can clear your search history and spam records.

For privacy questions, open a [GitHub issue](https://github.com/neuralstring/Gheychi-Lite/issues). Leave phone numbers, message contents, and verification codes out of public issues.
