package com.neuralstring.gheychilite;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

final class ComposePanel extends MessagePanel {
    interface RecipientChosen {
        void accept(String address);
    }

    static final int CONTACTS_PERMISSION_REQUEST = 7401;
    private static final String[] CONTACT_FIELDS = {Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL};
    private final Executor worker;
    private final RecipientChosen choose;
    private final EditText input;
    private final TextView empty;
    private final Button allowContacts;
    private final ListView list;
    private final Recipients adapter = new Recipients();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable filter = this::updateList;
    private final List<Recipient> recents = new ArrayList<>();
    private List<Recipient> contacts = new ArrayList<>();
    private boolean contactAccess;
    private boolean loading = true;
    private boolean askedForContacts;
    private int request;
    private boolean closed;

    ComposePanel(Activity activity, Executor worker, List<InboxActivity.Row> inbox,
                 boolean dark, boolean persian, int foreground, int secondary, int accent,
                 Runnable close, RecipientChosen choose) {
        super(activity, dark, persian, foreground, secondary, accent);
        this.worker = worker;
        this.choose = choose;

        header(close).addView(heading(words("New message", "پیام جدید")), new LayoutParams(0, -2, 1));

        int fill = dark ? 0xff23252a : 0xffffffff;
        int border = dark ? 0xff3b3e46 : 0xffcdd3d8;
        LinearLayout recipient = new LinearLayout(activity);
        recipient.setGravity(Gravity.CENTER_VERTICAL);
        recipient.setPaddingRelative(dp(14), 0, 0, 0);
        recipient.setMinimumHeight(dp(52));
        recipient.setBackground(surface(fill, 18, border));
        TextView to = label(words("To", "به"), 14, accent);
        to.setTypeface(Typeface.DEFAULT_BOLD);
        recipient.addView(to, new LayoutParams(-2, -2));

        input = editor(words("Name or phone number", "نام یا شماره تلفن"));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_FILTER);
        input.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        input.setBackgroundTintList(null);
        input.setBackground(null);
        input.setPaddingRelative(dp(12), 0, 0, 0);
        recipient.addView(input, new LayoutParams(0, dp(52), 1));
        ImageButton clear = new ImageButton(activity, null, android.R.attr.borderlessButtonStyle);
        applyIcon(clear, "ic_inbox_clear", secondary);
        clear.setScaleType(ImageView.ScaleType.CENTER);
        clear.setContentDescription(words("Clear recipient", "پاک کردن گیرنده"));
        clear.setVisibility(INVISIBLE);
        clear.setOnClickListener(view -> input.setText(""));
        recipient.addView(clear, new LayoutParams(dp(48), dp(48)));
        input.setOnFocusChangeListener((view, focused) -> recipient.setBackground(surface(fill, 18, focused ? accent : border)));
        LayoutParams field = new LayoutParams(-1, -2);
        field.setMargins(dp(12), dp(4), dp(12), dp(10));
        addView(recipient, field);

        FrameLayout results = new FrameLayout(activity);
        results.setBackgroundColor(dark ? 0xff1e1f22 : 0xffffffff);
        list = new ListView(activity);
        list.setDivider(null);
        list.setPadding(0, dp(4), 0, dp(4));
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> open(adapter.getItem(index)));
        results.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = label("", 15, secondary);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(18), dp(8), dp(18), dp(8));
        empty.setVisibility(GONE);
        results.addView(empty, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        addView(results, new LayoutParams(-1, 0, 1));

        allowContacts = button(words("Allow access to contacts", "اجازهٔ دسترسی به مخاطبان"));
        allowContacts.setVisibility(GONE);
        allowContacts.setOnClickListener(view -> requestContacts());
        addView(allowContacts, new LayoutParams(-1, dp(48)));

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                clear.setVisibility(text.length() == 0 ? INVISIBLE : VISIBLE);
                main.removeCallbacks(filter);
                main.postDelayed(filter, 55);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO && (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER))
                return false;
            if (event != null && event.getAction() != KeyEvent.ACTION_DOWN)
                return true;
            updateList();
            if (adapter.getCount() == 1 || !typedAddress(input.getText().toString()).isEmpty())
                open(adapter.getItem(0));
            return true;
        });

        updateRecent(inbox);
        refreshContacts();
    }

    void updateRecent(List<InboxActivity.Row> inbox) {
        recents.clear();
        HashSet<String> seen = new HashSet<>();
        for (InboxActivity.Row row : inbox) {
            String address = typedAddress(row.address);
            String key = lookupKey(address);
            if (key.length() >= 7 && seen.add(key)) {
                recents.add(new Recipient(row.name, address, ""));
                if (recents.size() == 8) break;
            }
        }
        updateList();
    }

    private void requestContacts() {
        if (!askedForContacts || activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)) {
            askedForContacts = true;
            activity.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, CONTACTS_PERMISSION_REQUEST);
            return;
        }

        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.getPackageName(), null));
        activity.startActivity(intent);
    }

    void refreshContacts() {
        if (closed) return;
        int generation = ++request;
        worker.execute(() -> {
            boolean allowed = activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
            List<Recipient> rows = allowed ? readContacts() : new ArrayList<>();
            main.post(() -> {
                if (closed || generation != request) return;
                contacts = rows;
                contactAccess = allowed;
                loading = false;
                updateList();
            });
        });
    }

    private List<Recipient> readContacts() {
        List<Recipient> rows = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        try (Cursor cursor = activity.getContentResolver().query(Phone.CONTENT_URI, CONTACT_FIELDS, null, null, null)) {
            if (cursor == null) return rows;
            while (cursor.moveToNext()) {
                String name = cursor.getString(0);
                String number = typedAddress(cursor.getString(1));
                if (TextUtils.isEmpty(name) || number.isEmpty() || !seen.add(name + "|" + lookupKey(number))) continue;
                String type = Phone.getTypeLabel(activity.getResources(), cursor.getInt(2), cursor.getString(3)).toString();
                rows.add(new Recipient(name, number, type));
            }
        } catch (RuntimeException ignored) {
            // Permission or contact provider can change while the page is open.
        }
        Collator sort = Collator.getInstance(persian ? new Locale("fa", "IR") : Locale.getDefault());
        java.util.Collections.sort(rows, (first, second) -> sort.compare(first.title, second.title));
        return rows;
    }

    private void updateList() {
        String query = input.getText().toString().trim();
        String typed = typedAddress(query);
        String digits = lookupKey(typed);
        String folded = query.toLowerCase(Locale.ROOT);
        ArrayList<Recipient> rows = new ArrayList<>();
        HashSet<String> shown = new HashSet<>();
        if (!typed.isEmpty()) rows.add(new Recipient(words("Use ", "انتخاب ") + typed, typed, ""));
        addMatches(rows, recents, shown, folded, digits, words("Recent conversations", "گفتگوهای اخیر"));
        addMatches(rows, contacts, shown, folded, digits, words("Contacts", "مخاطبان"));
        adapter.rows = rows;
        adapter.notifyDataSetChanged();
        allowContacts.setVisibility(!loading && !contactAccess && query.isEmpty() ? VISIBLE : GONE);
        empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
        empty.setText(loading ? words("Loading contacts…", "در حال بارگیری مخاطبان…")
                : query.isEmpty() ? words("Enter a phone number", "شماره‌ای وارد کنید")
                : words("No matching contacts", "مخاطبی پیدا نشد"));
    }

    private void addMatches(List<Recipient> rows, List<Recipient> source, HashSet<String> shown,
                            String folded, String digits, String heading) {
        boolean needHeading = folded.isEmpty();
        for (Recipient entry : source) {
            if (!matches(entry, folded, digits) || !shown.add(entry.title + "|" + entry.key)) continue;
            if (needHeading) {
                rows.add(new Recipient(heading, "", ""));
                needHeading = false;
            }
            rows.add(entry);
        }
    }

    private static boolean matches(Recipient item, String name, String digits) {
        return item.folded.contains(name) || (!digits.isEmpty() && item.key.contains(digits));
    }

    static String typedAddress(String number) {
        if (number == null) return "";
        String value = number.trim();
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int digit = Character.digit(c, 10);
            if (digit >= 0) result.append((char) ('0' + digit));
            else if (c == '+' && i == 0) result.append(c);
            else if (c != ' ' && c != '-' && c != '(' && c != ')' && c != '.') return "";
        }
        return result.length() == 0 || result.toString().equals("+") ? "" : result.toString();
    }

    private static String lookupKey(String number) {
        String digits = number.startsWith("+") ? number.substring(1) : number;
        if (digits.length() == 12 && digits.startsWith("98")) return digits.substring(2);
        if (digits.length() == 11 && digits.startsWith("0")) return digits.substring(1);
        return digits;
    }

    void dispose() {
        closed = true;
        main.removeCallbacksAndMessages(null);
    }

    private void open(Recipient row) {
        if (!closed && row != null && !row.number.isEmpty()) choose.accept(row.number);
    }

    private static final class Recipient {
        final String title;
        final String number;
        final String type;
        final String key;
        final String folded;

        Recipient(String title, String number, String type) {
            this.title = title;
            this.number = number;
            this.type = type;
            key = lookupKey(number);
            folded = title.toLowerCase(Locale.ROOT);
        }
    }

    private final class Recipients extends BaseAdapter {
        List<Recipient> rows = new ArrayList<>();

        @Override public int getCount() { return rows.size(); }
        @Override public Recipient getItem(int index) { return rows.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int index) { return !getItem(index).number.isEmpty(); }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int index) { return isEnabled(index) ? 0 : 1; }
        @Override public View getView(int index, View convert, ViewGroup parent) {
            Recipient entry = getItem(index);
            if (entry.number.isEmpty()) {
                TextView heading = convert == null ? label("", 13, accent) : (TextView) convert;
                heading.setPaddingRelative(dp(18), dp(10), dp(18), dp(4));
                heading.setTypeface(Typeface.DEFAULT_BOLD);
                heading.setText(entry.title);
                return heading;
            }

            LinearLayout row = (LinearLayout) convert;
            if (row == null) {
                row = new LinearLayout(activity);
                row.setOrientation(VERTICAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPaddingRelative(dp(18), dp(8), dp(18), dp(8));
                row.setMinimumHeight(dp(56));
                TextView title = label("", 16, foreground);
                title.setSingleLine();
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title);
                row.addView(label("", 13, secondary));
            }
            ((TextView) row.getChildAt(0)).setText(entry.title);
            TextView details = (TextView) row.getChildAt(1);
            details.setText(entry.type.isEmpty() ? entry.number : entry.type + " · ‎" + entry.number + "‎");
            details.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
            details.setVisibility(entry.title.endsWith(entry.number) ? GONE : VISIBLE);
            return row;
        }
    }
}
