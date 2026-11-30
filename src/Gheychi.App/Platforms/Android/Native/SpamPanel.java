package com.neuralstring.gheychilite;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.concurrent.Executor;

final class SpamPanel extends MessagePanel {
    private static final Uri SERVICES = Uri.parse("content://com.neuralstring.gheychilite.managed-services");
    private static final Uri CHANGES = Uri.withAppendedPath(SERVICES, "spam");
    private final Executor worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MessageDates dates;
    private final Rows adapter = new Rows();
    private final TextView status;
    private final Button more;
    private final Runnable refresh = () -> load(false);
    private final ContentObserver changes = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            if (closed) return;
            main.removeCallbacks(refresh);
            main.postDelayed(refresh, 120);
        }
    };
    private boolean first = true;
    private boolean closed;
    private boolean busy;
    private boolean observing;
    private long before;
    private long beforeId;
    private int request;
    private AlertDialog dialog;

    SpamPanel(Activity activity, Executor worker, boolean dark, boolean persian, MessageDates dates, int foreground,
              int secondary, int accent, Runnable close) {
        super(activity, dark, persian, foreground, secondary, accent);
        this.worker = worker;
        this.dates = dates;

        LinearLayout header = header(close);
        header.addView(heading(words("Spam", "هرزنامه")), new LayoutParams(0, WRAP_CONTENT, 1));

        FrameLayout results = new FrameLayout(activity);
        results.setBackgroundColor(dark ? 0xff1e1f22 : 0xffffffff);
        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, index, id) -> detail(adapter.getItem(index)));
        results.addView(list, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        status = label(words("Loading spam…", "در حال بارگیری هرزنامه‌ها…"), 15, secondary);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(14), dp(12), dp(14), dp(12));
        results.addView(status, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER));
        addView(results, new LayoutParams(MATCH_PARENT, 0, 1));

        more = button(words("Older spam", "هرزنامه‌های قدیمی‌تر"));
        more.setOnClickListener(view -> load(true));
        more.setVisibility(GONE);
        addView(more, new LayoutParams(MATCH_PARENT, dp(48)));

        try {
            activity.getContentResolver().registerContentObserver(CHANGES, false, changes);
            observing = true;
        } catch (RuntimeException ignored) {
            // The folder still works by querying the store.
        }
        load(false);
    }

    void dispose() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        if (observing) activity.getContentResolver().unregisterContentObserver(changes);
        if (dialog != null) dialog.dismiss();
    }

    private void load(boolean append) {
        if (closed) return;
        int token = ++request;
        Bundle args = new Bundle();
        args.putBoolean("opened", first);
        if (append) {
            args.putLong("before", before);
            args.putLong("id", beforeId);
        }
        more.setEnabled(false);
        worker.execute(() -> {
            Bundle page = call("native_spam_page", args);
            main.post(() -> {
                if (closed || request != token) return;
                more.setEnabled(true);
                if (page == null) {
                    display(words("Spam unavailable. Tap to retry.", "هرزنامه در دسترس نیست. برای تلاش دوباره بزنید."),
                            () -> load(append));
                    return;
                }
                first = false;
                if (!append) adapter.rows.clear();
                Parcelable[] rows = page.getParcelableArray("rows");
                if (rows != null) {
                    for (Parcelable row : rows)
                        if (row instanceof Bundle) adapter.rows.add(new Item((Bundle) row));
                }
                adapter.notifyDataSetChanged();
                before = page.getLong("before");
                beforeId = page.getLong("id");
                more.setVisibility(beforeId > 0 ? VISIBLE : GONE);
                String empty = beforeId > 0 ? words("No messages on this page", "در این صفحه پیامی نیست")
                        : words("No spam messages", "هرزنامه‌ای نیست");
                display(adapter.rows.isEmpty() ? empty : "", null);
            });
        });
    }

    private void detail(Item row) {
        if (busy || closed) return;
        busy = true;
        Bundle args = new Bundle();
        args.putLong("id", row.id);
        worker.execute(() -> {
            Bundle item = call("native_spam_item", args);
            main.post(() -> {
                busy = false;
                if (closed) return;
                if (item == null) {
                    notifyFailure();
                    load(false);
                    return;
                }

                Item selected = new Item(item);
                ScrollView scroll = new ScrollView(activity);
                TextView content = label(selected.body, 16, foreground);
                content.setTextColor(dark ? 0xff1e1f22 : foreground);
                content.setTextIsSelectable(true);
                content.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
                content.setPadding(dp(24), dp(16), dp(24), dp(12));
                scroll.addView(content);
                dialog = new AlertDialog.Builder(activity)
                        .setTitle(selected.sender)
                        .setView(scroll)
                        .setPositiveButton(words("Restore", "بازگردانی"), (window, id) -> restoreOptions(selected))
                        .setNeutralButton(words("Delete", "حذف"), (window, id) -> confirmDelete(selected))
                        .setNegativeButton(words("Close", "بستن"), null)
                        .show();
            });
        });
    }

    private void restoreOptions(Item item) {
        dialog = new AlertDialog.Builder(activity)
                .setTitle(words("Restore message", "بازگردانی پیام"))
                .setItems(new CharSequence[]{words("Restore to inbox", "بازگردانی به صندوق"),
                        words("Restore and trust sender", "بازگردانی و اعتماد به فرستنده")},
                        (window, choice) -> act(item, true, choice == 1))
                .setNegativeButton(words("Cancel", "لغو"), null)
                .show();
    }

    private void confirmDelete(Item item) {
        dialog = new AlertDialog.Builder(activity)
                .setTitle(words("Delete spam message?", "هرزنامه حذف شود؟"))
                .setMessage(words("This message will be deleted permanently.", "این پیام برای همیشه حذف می‌شود."))
                .setNegativeButton(words("Cancel", "لغو"), null)
                .setPositiveButton(words("Delete", "حذف"), (window, id) -> act(item, false, false))
                .show();
    }

    private void act(Item item, boolean restore, boolean trust) {
        if (busy || closed) return;
        busy = true;
        Bundle args = new Bundle();
        args.putLong("id", item.id);
        args.putBoolean("restore", restore);
        args.putBoolean("trust", trust);
        worker.execute(() -> {
            Bundle outcome = call("native_spam_action", args);
            main.post(() -> {
                busy = false;
                if (closed) return;
                if (outcome == null || !outcome.getBoolean("changed")) notifyFailure();
                load(false);
            });
        });
    }

    private Bundle call(String method, Bundle args) {
        try {
            return activity.getContentResolver().call(SERVICES, method, null, args);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private void notifyFailure() {
        android.widget.Toast.makeText(activity, words("Couldn't complete this action", "این عملیات انجام نشد"),
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private void display(String text, Runnable retry) {
        status.setText(text);
        status.setVisibility(text.isEmpty() ? GONE : VISIBLE);
        status.setOnClickListener(retry == null ? null : view -> retry.run());
        status.setClickable(retry != null);
    }

    private static final class Item {
        final long id;
        final long time;
        final String sender;
        final String body;

        Item(Bundle item) {
            id = item.getLong("id");
            time = item.getLong("time");
            sender = item.getString("sender", "");
            body = item.getString("body", "");
        }
    }

    private final class Rows extends BaseAdapter {
        final ArrayList<Item> rows = new ArrayList<>();
        @Override public int getCount() { return rows.size(); }
        @Override public Item getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return rows.get(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View reusable, ViewGroup parent) {
            LinearLayout row;
            if (reusable == null) {
                row = new LinearLayout(activity);
                row.setOrientation(VERTICAL);
                row.setPaddingRelative(dp(18), dp(9), dp(18), dp(9));
                TextView title = label("", 16, foreground);
                title.setSingleLine();
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title);
                TextView body = label("", 14, secondary);
                body.setMaxLines(2);
                body.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(body);
                TextView date = label("", 12, secondary);
                date.setTextDirection(persian ? TEXT_DIRECTION_RTL : TEXT_DIRECTION_LTR);
                row.addView(date);
            } else row = (LinearLayout) reusable;
            Item item = getItem(position);
            ((TextView) row.getChildAt(0)).setText(item.sender);
            ((TextView) row.getChildAt(1)).setText(item.body);
            ((TextView) row.getChildAt(2)).setText(dates.dateTime(item.time));
            return row;
        }
    }
}
