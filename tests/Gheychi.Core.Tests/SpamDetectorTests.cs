using Gheychi.Core.Spam;
using Xunit;

namespace Gheychi.Core.Tests;

public sealed class SpamDetectorTests
{
    private sealed class FakeClassifier(SpamScore? score) : ISpamClassifier
    {
        public int Calls { get; private set; }

        public Task<SpamScore?> ScoreAsync(string text, CancellationToken cancellationToken = default)
        {
            Calls++;
            return Task.FromResult(score);
        }

        public Task WarmUpAsync(CancellationToken cancellationToken = default) => Task.CompletedTask;
    }

    private sealed class FakeSettings(float threshold) : ISpamSettings
    {
        public bool Enabled { get; set; } = true;
        public float Threshold { get; set; } = threshold;
        public int RetentionDays { get; set; } = SpamDetector.DefaultRetentionDays;
    }

    private sealed class FakeTrustedSenders(params string[] trusted) : ITrustedSenders
    {
        public bool IsTrusted(string address) => trusted.Contains(address);

        public void SetTrusted(string address, bool isTrusted)
        {
        }

        public IReadOnlyList<string> GetAll() => trusted;
    }

    private static SpamDetector Detector(FakeClassifier classifier, float threshold, params string[] trusted) =>
        new(classifier, new FakeSettings(threshold), new FakeTrustedSenders(trusted));

    [Fact]
    public async Task ScoreAtThreshold_IsSpam()
    {
        var detector = Detector(new FakeClassifier(new SpamScore(0.85f, 1)), 0.85f);

        Assert.Equal(new SpamVerdict(new SpamScore(0.85f, 1), 0.85f), await detector.DetectAsync("+989121234567", "win a prize", fromContact: false));
    }

    [Fact]
    public async Task ScoreBelowThreshold_IsNotSpam()
    {
        var detector = Detector(new FakeClassifier(new SpamScore(0.84f, 1)), 0.85f);

        Assert.Null(await detector.DetectAsync("+989121234567", "see you soon", fromContact: false));
    }

    [Fact]
    public async Task Contact_IsNeverClassified()
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.5f);

        Assert.Null(await detector.DetectAsync("+989121234567", "win a prize", fromContact: true));
        Assert.Equal(0, classifier.Calls);
    }

    [Theory]
    [InlineData("Liked “win a prize”")]
    [InlineData("Laughed at “click http://x.example now”")]
    public async Task Reaction_IsNeverClassified(string body)
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.5f);

        Assert.Null(await detector.DetectAsync("+989121234567", body, fromContact: false));
        Assert.Equal(0, classifier.Calls);
    }

    [Fact]
    public async Task TrustedSender_IsNeverClassified()
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.5f, "Bank");

        Assert.Null(await detector.DetectAsync("Bank", "win a prize", fromContact: false));
        Assert.Equal(0, classifier.Calls);
    }

    [Theory]
    [InlineData("Your verification code is 745269. Do not share it.")]
    [InlineData("کد تایید شما: ۷۴۵۲۶۹")]
    public async Task ConfidentVerificationCode_IsNeverClassified(string body)
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.85f);

        Assert.Null(await detector.DetectAsync("account", body, fromContact: false));
        Assert.Equal(0, classifier.Calls);
    }

    [Theory]
    [InlineData("فروشگاه نمونه\nبرای خرید بالای پانصد هزار تومان، هفتاد هزار تومان تخفیف بگیرید.\nکد: EXAMPLE25")]
    [InlineData("تخفیف فروشگاه آزمایشی\nکد به ترتیب ۱۷۰، ۲۷۰ و ۳۷۰ تومان: MARKET1, MARKET2, MARKET3")]
    [InlineData("برای خرید از فروشگاه نمونه با ارسال رایگان، از این کد استفاده کنید: SAMPLE")]
    [InlineData("Use promo code Sample25 for a discount on orders over $50.")]
    public async Task OrdinaryCheckoutCode_StaysInInboxEvenWhenTheModelWouldFlagIt(string body)
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.85f);

        Assert.Null(await detector.DetectAsync("merchant", body, fromContact: false));
        Assert.Equal(0, classifier.Calls);
    }

    [Theory]
    [InlineData("تخفیف خرید قسطي\nکد: EXAMPLE25")]
    [InlineData("فروشگاه نمونه، تخفیف ویژهٔ پرداخت از درگاه اسنپ‌پی\nکد: EXAMPLE25")]
    [InlineData("تخفیف خرید اعتباری\nکد: EXAMPLE25")]
    [InlineData("Free shipping with discount code SAMPLE25 when you pay later.")]
    [InlineData("کد تخفیف فروشگاه نمونه را در shop.example.test پیدا کنید.")]
    [InlineData("تخفیف ویژه، اطلاع از کد: ۵۰۰۰۰ تومان تخفیف بیشتر")]
    public async Task FinancingOfferOrPromotionWithoutAnActualCode_StillUsesTheModel(string body)
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = Detector(classifier, 0.85f);

        Assert.NotNull(await detector.DetectAsync("merchant", body, fromContact: false));
        Assert.Equal(1, classifier.Calls);
    }

    [Fact]
    public async Task FilterOff_IsNeverClassified()
    {
        var classifier = new FakeClassifier(new SpamScore(1f, 1));
        var detector = new SpamDetector(classifier, new FakeSettings(0.5f) { Enabled = false }, new FakeTrustedSenders());

        Assert.Null(await detector.DetectAsync("+989121234567", "win a prize", fromContact: false));
        Assert.Equal(0, classifier.Calls);
    }

    [Fact]
    public async Task NoModel_IsNotSpam()
    {
        var detector = Detector(new FakeClassifier(null), 0.5f);

        Assert.Null(await detector.DetectAsync("+989121234567", "win a prize", fromContact: false));
    }

    [Theory]
    [InlineData(0.85f, SpamConfidenceLevel.Likely, 85)]
    [InlineData(0.9499f, SpamConfidenceLevel.Likely, 94)]
    [InlineData(0.95f, SpamConfidenceLevel.VeryLikely, 95)]
    [InlineData(1f, SpamConfidenceLevel.VeryLikely, 99)]
    public void Confidence_LevelAndPercent(float probability, SpamConfidenceLevel level, int percent)
    {
        Assert.Equal(level, SpamConfidence.Level(probability));
        Assert.Equal(percent, SpamConfidence.Percent(probability));
    }
}
