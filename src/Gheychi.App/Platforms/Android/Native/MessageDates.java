package com.neuralstring.gheychilite;

import android.content.Context;
import android.text.BidiFormatter;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;

/** Local date and time formatting for one Minimal UI view or inbox refresh. */
final class MessageDates {
    private final GregorianCalendar calendar = new GregorianCalendar();
    private final DateFormat gregorian;
    private DateFormat clock;
    private final Context context;
    private final Locale locale;
    private final BidiFormatter bidi;
    private final boolean persian;
    private final boolean solarFirst;

    MessageDates(Context context, Locale locale, int calendarChoice) {
        this.context = context;
        this.locale = locale;
        persian = "fa".equals(locale.getLanguage());
        solarFirst = calendarChoice == 1 || (calendarChoice == 0 && persian);
        bidi = BidiFormatter.getInstance(persian);
        gregorian = DateFormat.getDateInstance(DateFormat.MEDIUM, locale);
        gregorian.setCalendar(calendar);
    }

    int dayKey(long stamp) {
        calendar.setTimeInMillis(stamp);
        return calendar.get(Calendar.YEAR) * 400 + calendar.get(Calendar.DAY_OF_YEAR);
    }

    String time(long stamp) {
        if (clock == null) {
            String skeleton = android.text.format.DateFormat.is24HourFormat(context) ? "Hm" : "hm";
            clock = new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale);
            clock.setTimeZone(calendar.getTimeZone());
        }
        return clock.format(new Date(stamp));
    }

    String date(long stamp) {
        return format(stamp, " · ", false);
    }

    String dateTime(long stamp) {
        String day = date(stamp);
        return day.isEmpty() ? day : day + " · " + bidi.unicodeWrap(time(stamp));
    }

    String inbox(long stamp, boolean today) {
        return format(stamp, "\n", today);
    }

    private String format(long stamp, String separator, boolean includeTime) {
        if (stamp <= 0 || stamp > 253402300799999L) return "";
        // The Gregorian format updates the same calendar used for Solar Hijri conversion.
        String western = bidi.unicodeWrap(gregorian.format(new Date(stamp)));
        String solar = SolarInboxDate.format(calendar, persian);
        if (solar == null) return includeTime ? western + " · " + bidi.unicodeWrap(time(stamp)) : western;
        solar = bidi.unicodeWrap(solar);
        String first = solarFirst ? solar : western;
        String second = solarFirst ? western : solar;
        if (includeTime) first += " · " + bidi.unicodeWrap(time(stamp));
        return first + separator + second;
    }
}
