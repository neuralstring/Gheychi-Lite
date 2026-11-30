namespace Gheychi.App;

public static class AppBuildFeatures
{
#if !SPAM_REPORTING
    public const bool FeedbackAndSpamReportingEnabled = false;
#else
    public const bool FeedbackAndSpamReportingEnabled = true;
#endif
}
