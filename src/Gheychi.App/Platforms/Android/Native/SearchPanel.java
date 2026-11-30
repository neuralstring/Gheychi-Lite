package com.neuralstring.gheychilite;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;


final class SearchPanel extends MessagePanel {
    interface InboxSource { List<InboxActivity.Row> get(); }
    interface ResultChosen {
        void open(long thread, String address, String name, long id, long date);
    }

    private final Executor worker;
    private final InboxSource inbox;
    private final Locale locale;
    private final int calendarChoice;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final EditText query;
    private final TextView status;
    private final Button more;
    private final Results adapter = new Results();
    private final Runnable filter = () -> search(false);
    private CancellationSignal pending;
    private SmsRows last;
    private boolean closed;

    SearchPanel(Activity activity, Executor worker, InboxSource inbox, boolean dark,
                boolean persian, Locale locale, int calendarChoice, int foreground, int secondary, int accent,
                Runnable close, ResultChosen choose) {
        super(activity, dark, persian, foreground, secondary, accent);
        this.worker = worker;
        this.inbox = inbox;
        this.locale = locale;
        this.calendarChoice = calendarChoice;

        LinearLayout header = header(close);
        query = editor(words("Search messages or numbers", "جستجوی پیام‌ها یا شماره‌ها"));
        query.setSingleLine(true);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_FILTER);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        header.addView(query, new LayoutParams(0, dp(48), 1));
        Button clear = button("×");
        clear.setContentDescription(words("Clear search", "پاک کردن جستجو"));
        clear.setVisibility(INVISIBLE);
        clear.setOnClickListener(view -> query.setText(""));
        header.addView(clear, new LayoutParams(dp(48), dp(48)));

        FrameLayout results = new FrameLayout(activity);
        results.setBackgroundColor(dark ? 0xff1e1f22 : 0xffffffff);
        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, item, position, id) -> {
            Result row = adapter.rows.get(position);
            hideKeyboard();
            choose.open(row.thread, row.address, row.title, row.id, row.date);
        });
        results.addView(list, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        status = label(words("Enter a name, number, or message text", "نام، شماره یا متن پیام را وارد کنید"), 15, secondary);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        results.addView(status, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER));
        addView(results, new LayoutParams(MATCH_PARENT, 0, 1));
        more = button(words("More results", "نتایج بیشتر"));
        more.setVisibility(GONE);
        more.setOnClickListener(view -> search(true));
        addView(more, new LayoutParams(MATCH_PARENT, dp(48)));

        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                clear.setVisibility(text.length() == 0 ? INVISIBLE : VISIBLE);
                cancel();
                adapter.rows.clear();
                adapter.notifyDataSetChanged();
                more.setVisibility(GONE);
                status.setVisibility(VISIBLE);
                status.setText(text.toString().trim().isEmpty()
                        ? words("Enter a name, number, or message text", "نام، شماره یا متن پیام را وارد کنید")
                        : words("Searching…", "در حال جستجو…"));
                main.postDelayed(filter, 125);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        query.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                search(false);
                hideKeyboard();
                return true;
            }
            return false;
        });
    }

    void focusSearch() { showKeyboard(query); }

    void dispose() {
        closed = true;
        cancel();
    }

    private void cancel() {
        main.removeCallbacks(filter);
        CancellationSignal run = pending;
        pending = null;
        // CancellationSignal.cancel can issue a synchronous Binder call. Invalidating the run
        // immediately keeps stale results away, and cancellation is done off the UI thread.
        if (run != null) worker.execute(run::cancel);
    }

    private void search(boolean append) {
        if (closed) return;
        cancel();
        String text = query.getText().toString().trim();
        if (text.isEmpty()) return;
        List<InboxActivity.Row> source = inbox.get();
        SmsRows after = append ? last : null;
        CancellationSignal run = new CancellationSignal();
        pending = run;
        more.setEnabled(false);
        worker.execute(() -> {
            try {
                List<Result> results = new ArrayList<>();
                MessageDates dates = new MessageDates(activity, locale, calendarChoice);
                String term = SmsRows.searchKey(text);
                if (!append) {
                    for (InboxActivity.Row row : source) {
                        if (SmsRows.searchKey(row.name).contains(term) || SmsRows.searchKey(row.address).contains(term))
                            results.add(new Result(row.id, 0, row.date, row.address, row.name, row.snippet,
                                    dates.date(row.date)));
                        if (results.size() == SmsRows.PAGE_SIZE) break;
                    }
                }
                List<SmsRows> found = SmsRows.search(activity.getContentResolver(), text, after, run);
                java.util.Map<Long, InboxActivity.Row> threads = new java.util.HashMap<>();
                for (InboxActivity.Row row : source) threads.put(row.id, row);
                int count = Math.min(found.size(), SmsRows.PAGE_SIZE);
                for (int i = 0; i < count; i++) {
                    SmsRows sms = found.get(i);
                    InboxActivity.Row thread = threads.get(sms.thread);
                    results.add(new Result(sms.thread, sms.id, sms.date, sms.address,
                            thread == null ? sms.address : thread.name, sms.body, dates.date(sms.date)));
                }
                SmsRows end = count == 0 ? null : found.get(count - 1);
                main.post(() -> {
                    if (closed || pending != run) return;
                    pending = null;
                    if (!append) adapter.rows.clear();
                    adapter.rows.addAll(results);
                    adapter.notifyDataSetChanged();
                    last = end;
                    status.setText(words("No matching messages", "پیام مطابقی پیدا نشد"));
                    status.setVisibility(adapter.rows.isEmpty() ? VISIBLE : GONE);
                    more.setEnabled(true);
                    more.setVisibility(found.size() > count ? VISIBLE : GONE);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    if (closed || pending != run) return;
                    pending = null;
                    status.setText(words("Search unavailable. Tap to retry.", "جستجو در دسترس نیست. برای تلاش دوباره بزنید."));
                    status.setVisibility(VISIBLE);
                    status.setOnClickListener(view -> search(false));
                    more.setEnabled(true);
                });
            }
        });
    }

    private static final class Result {
        final long thread;
        final long id;
        final long date;
        final String address;
        final String title;
        final String body;
        final String displayDate;

        Result(long thread, long id, long date, String address, String title, String body, String displayDate) {
            this.thread = thread;
            this.id = id;
            this.date = date;
            this.address = address;
            this.title = title;
            this.body = body;
            this.displayDate = displayDate;
        }
    }

    private final class Results extends BaseAdapter {
        final List<Result> rows = new ArrayList<>();
        @Override public int getCount() { return rows.size(); }
        @Override public Result getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View view, ViewGroup parent) {
            LinearLayout row;
            if (view == null) {
                row = new LinearLayout(activity);
                row.setOrientation(VERTICAL);
                row.setPaddingRelative(dp(18), dp(9), dp(18), dp(9));
                TextView title = label("", 16, foreground);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(title);
                TextView body = label("", 14, secondary);
                body.setMaxLines(2);
                body.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(body);
                TextView date = label("", 12, secondary);
                date.setTextDirection(persian ? TEXT_DIRECTION_RTL : TEXT_DIRECTION_LTR);
                row.addView(date);
            } else row = (LinearLayout) view;
            Result result = getItem(position);
            ((TextView) row.getChildAt(0)).setText(result.title);
            ((TextView) row.getChildAt(1)).setText(result.body);
            TextView date = (TextView) row.getChildAt(2);
            date.setText(result.displayDate);
            date.setVisibility(result.displayDate.isEmpty() ? GONE : VISIBLE);
            return row;
        }
    }
}
