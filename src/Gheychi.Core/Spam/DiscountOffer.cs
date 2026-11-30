using System.Text.RegularExpressions;

namespace Gheychi.Core.Spam;

internal static partial class DiscountOffer
{
    private const string CodeLabel = @"(?<!\w)(?:کد(?:ت)?|(?:discount|promo|coupon|voucher)[ \t]+code)";
    private const string CodeEnd = @"(?![\w/-]|\.\w|[ \t]*(?:[%٪]|تومان|تومن|ریال))";
    private const string CodeToken = @"(?=[A-Z0-9_-]{3,32}" + CodeEnd + @")[A-Z0-9_-]*[A-Z][A-Z0-9_-]*";
    private const string NumericCode = @"[0-9۰-۹٠-٩]{4,8}" + CodeEnd;
    private const string CodeSeparator = @"(?:[ \t]*[:：=]|[ \t]+[^\r\n:：]{1,64}[:：])[ \t\r\n]*";

    public static bool HasCheckoutCode(string body)
    {
        var text = body.Replace('ي', 'ی').Replace('ك', 'ک').Replace('‌', ' ');
        return DiscountLanguage().IsMatch(text) && !Financing().IsMatch(text) && CheckoutCode().IsMatch(text);
    }

    [GeneratedRegex(@"تخفیف|ارسال[ \t]+رایگان|پرداخت[ \t]+کمتر|هدیه[ \t]+برای[ \t]+خرید|(?:پاداش|طلای[ \t]+دیجیتال)[^\r\n]{0,64}فعال|\b(?:discount|coupon|voucher|free shipping|promo code)\b",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex DiscountLanguage();

    [GeneratedRegex(@"اقساط(?:ی)?|قسط(?:ی|ه|[ \t]*ای)\b|(?:خرید|پرداخت|فروش)[ \t]+اعتباری|(?:درگاه|وام)[ \t]+(?:اسنپ[ \t]*پی|دیجی[ \t]*پی)|\b(?:instal{1,2}ments?|pay[ \t]+later)\b",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex Financing();

    // A code can follow a short caption such as “کد به ترتیب …:” before several actual codes.
    // Require a letter in a bare token so an amount next to the word “code” does not qualify.
    [GeneratedRegex(CodeLabel + @"(?:" + CodeSeparator + @"(?:" + CodeToken + "|" + NumericCode + @")|[ \t]*" + CodeToken + @")",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex CheckoutCode();
}
