namespace Gheychi.Core.Services;

public static class SmsTimestamp
{
    // A malformed provider value must not hide the rest of a conversation. Keep the raw
    // provider value for query ordering and identity checks, and use a safe date for display.
    private const long MaxUnixMillis = 253402300799999L;

    public static DateTime LocalDate(long providerMillis) =>
        DateTimeOffset.FromUnixTimeMilliseconds(providerMillis is >= 0 and <= MaxUnixMillis ? providerMillis : 0).LocalDateTime;
}
