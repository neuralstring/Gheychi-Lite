using Gheychi.Core.Services;
using Xunit;

namespace Gheychi.Core.Tests;

public sealed class SmsTimestampTests
{
    [Theory]
    [InlineData(long.MinValue)]
    [InlineData(-1)]
    [InlineData(long.MaxValue)]
    public void InvalidProviderDatesHaveASafeFallback(long milliseconds) =>
        Assert.Equal(DateTimeOffset.UnixEpoch.LocalDateTime, SmsTimestamp.LocalDate(milliseconds));

    [Fact]
    public void ValidProviderDateRetainsItsInstantInLocalTime()
    {
        const long milliseconds = 1795590000123;
        Assert.Equal(milliseconds, new DateTimeOffset(SmsTimestamp.LocalDate(milliseconds)).ToUnixTimeMilliseconds());
    }
}
