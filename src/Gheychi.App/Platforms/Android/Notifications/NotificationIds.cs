namespace Gheychi.App.Platforms.Android.Notifications;

internal static class NotificationIds
{
    public const string ChannelMessages = "messages";
    public const string GroupKey = "com.neuralstring.gheychilite.MESSAGES";
    public const int SummaryId = 1;

    public const string ChannelSpamDigest = "spam_digest";
    public const string SpamDigestGroupKey = "com.neuralstring.gheychilite.SPAM_DIGEST";
    public const int SpamDigestId = 2;

    public const string ChannelDelivery = "delivery_reports";
    public const string DeliveryGroupKey = "com.neuralstring.gheychilite.DELIVERY";
    public const string DeliveryTag = "delivery";

#if SELF_UPDATE
    public const string ChannelUpdates = "app_updates";
    public const string UpdateGroupKey = "com.neuralstring.gheychilite.UPDATES";
    public const int UpdateId = 3;
#endif

    public const string ExtraThreadId = "com.neuralstring.gheychilite.THREAD_ID";
    public const string ExtraAddress = "com.neuralstring.gheychilite.ADDRESS";
    public const string ExtraName = "com.neuralstring.gheychilite.NAME";
    public const string ExtraSubId = "com.neuralstring.gheychilite.SUB_ID";
    public const string ExtraMessageId = "com.neuralstring.gheychilite.MESSAGE_ID";
    public const string ExtraMessageTimestamp = "com.neuralstring.gheychilite.MESSAGE_TIMESTAMP";
    public const string ExtraOpenSpamTab = "com.neuralstring.gheychilite.OPEN_SPAM_TAB";
#if NATIVE_INBOX
    public const string ActionOpenNotification = "com.neuralstring.gheychilite.OPEN_NOTIFICATION";
#endif
#if SELF_UPDATE
    public const string ExtraOpenAbout = "com.neuralstring.gheychilite.OPEN_ABOUT";
#endif

    private const int ThreadIdBase = 1000;
    private const int ThreadIdRange = 100_000_000;

    public static int ForThread(long threadId) => ThreadIdBase + (int)(threadId % ThreadIdRange);

    /// <summary>Request codes must differ per thread and per action, or the PendingIntents overwrite each other.</summary>
    public static int RequestCode(long threadId, PendingSlot slot) => ForThread(threadId) * 4 + (int)slot;

    public enum PendingSlot
    {
        Open = 0,
        MarkRead = 1,
        Reply = 2,
        CopyCode = 3
    }
}
