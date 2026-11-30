package com.neuralstring.gheychilite;

import android.content.ContentResolver;
import android.database.Cursor;
import android.os.CancellationSignal;
import android.provider.Telephony;

import java.util.ArrayList;
import java.util.List;

final class SmsRows {
    static final int PAGE_SIZE = 48;
    private static final String[] BASIC_FIELDS = {"_id", "thread_id", "address", "body", "date", "type", "status", "read"};
    private static final String[] FIELDS = {"_id", "thread_id", "address", "body", "date", "type", "status", "read", "sub_id"};
    private static volatile boolean hasSubscriptionColumn = true;

    static List<SmsRows> read(ContentResolver resolver, String filter, String[] args, int limit,
                             CancellationSignal cancellation) {
        ArrayList<SmsRows> rows = new ArrayList<>();
        String sort = "date DESC, _id DESC LIMIT " + limit;
        try (Cursor cursor = query(resolver, filter, args, sort, cancellation)) {
            if (cursor == null) throw new IllegalStateException("SMS provider returned no cursor");
            while (rows.size() < limit && cursor.moveToNext()) {
                cancellation.throwIfCanceled();
                rows.add(new SmsRows(cursor));
            }
        }
        return rows;
    }

    private static Cursor query(ContentResolver resolver, String filter, String[] args,
                                String sort, CancellationSignal cancellation) {
        if (hasSubscriptionColumn) {
            try {
                return resolver.query(Telephony.Sms.CONTENT_URI, FIELDS, filter, args, sort, cancellation);
            } catch (android.database.SQLException | IllegalArgumentException unsupported) {
                String detail = unsupported.getMessage();
                if (detail == null || !detail.contains("sub_id")) throw unsupported;
                hasSubscriptionColumn = false;
            }
        }
        return resolver.query(Telephony.Sms.CONTENT_URI, BASIC_FIELDS, filter, args, sort, cancellation);
    }

    static int lastIncomingSubscription(ContentResolver resolver, long thread) {
        if (!hasSubscriptionColumn) return -1;
        try (Cursor cursor = resolver.query(Telephony.Sms.CONTENT_URI, new String[]{"sub_id"},
                "thread_id = ? AND type = 1", new String[]{Long.toString(thread)}, "date DESC, _id DESC LIMIT 1")) {
            return cursor != null && cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getInt(0) : -1;
        }
    }

    static List<SmsRows> search(ContentResolver resolver, String query, SmsRows last, CancellationSignal cancellation) {
        String needle = searchPattern(query);
        List<String> args = new ArrayList<>();
        args.add(needle);
        args.add(needle);
        String filter = "type != 3 AND (body GLOB ? OR address GLOB ?)";
        if (last != null) {
            filter += " AND (date < ? OR (date = ? AND _id < ?))";
            args.add(Long.toString(last.date));
            args.add(Long.toString(last.date));
            args.add(Long.toString(last.id));
        }
        return read(resolver, filter, args.toArray(new String[0]), PAGE_SIZE + 1, cancellation);
    }

    static String searchKey(String text) {
        StringBuilder key = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) key.append(fold(text.charAt(i)));
        return key.toString();
    }

    static String searchPattern(String text) {
        // SQLite's GLOB supports character alternatives and bound patterns. This makes the digit
        // and letter choice independent at each position, even when one SMS mixes keyboards.
        StringBuilder result = new StringBuilder("*");
        for (int i = 0; i < text.length(); i++) {
            char value = fold(text.charAt(i));
            if (value >= '0' && value <= '9') {
                int digit = value - '0';
                result.append('[').append(value).append((char) ('۰' + digit)).append((char) ('٠' + digit)).append(']');
            } else if (value == 'ی') {
                result.append("[یيى]");
            } else if (value == 'ک') {
                result.append("[کك]");
            } else if (value == '[' || value == ']' || value == '*' || value == '?') {
                result.append('[').append(value).append(']');
            } else {
                char upper = Character.toUpperCase(value);
                if (upper != value) result.append('[').append(value).append(upper).append(']');
                else result.append(value);
            }
        }
        return result.append('*').toString();
    }

    private static char fold(char value) {
        if (value >= '۰' && value <= '۹') return (char) ('0' + value - '۰');
        if (value >= '٠' && value <= '٩') return (char) ('0' + value - '٠');
        if (value == 'ي' || value == 'ى') return 'ی';
        if (value == 'ك') return 'ک';
        return Character.toLowerCase(value);
    }

    final long id;
    final long thread;
    final String address;
    final String body;
    final long date;
    final int type;
    final int status;
    final boolean unread;
    final int subscription;

    private SmsRows(Cursor row) {
        id = row.getLong(0);
        thread = row.getLong(1);
        address = row.isNull(2) ? "" : row.getString(2);
        body = row.isNull(3) ? "" : row.getString(3);
        date = row.getLong(4);
        type = row.getInt(5);
        status = row.getInt(6);
        unread = row.getInt(7) == 0 && type == 1;
        subscription = row.getColumnCount() > 8 && !row.isNull(8) ? row.getInt(8) : -1;
    }
}
