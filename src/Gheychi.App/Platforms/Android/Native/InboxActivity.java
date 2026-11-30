package com.neuralstring.gheychilite;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class InboxActivity extends Activity {
    private static final String PREFIX = "com.neuralstring.gheychilite.";
    private static final String OPEN_NOTIFICATION = PREFIX + "OPEN_NOTIFICATION";
    private static final Uri CONVERSATIONS = Uri.parse("content://mms-sms/conversations?simple=true");
    private static final Uri ADDRESSES = Uri.parse("content://mms-sms/canonical-addresses");
    private static final String[] ADDRESS_FIELDS = {"_id", "address"};
    private static final Uri UI_WARMUP = Uri.parse("content://com.neuralstring.gheychilite.managed-services");
    private static final String[] CONTACT_FIELDS =
            {ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService screenWorker = Executors.newFixedThreadPool(2);
    private final ExecutorService chatCommands = Executors.newSingleThreadExecutor();
    private final Runnable reload = this::load;
    private final Runnable warmWorkspace = this::prepareWorkspace;
    private final ContentObserver changes = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            main.removeCallbacks(reload);
            main.postDelayed(reload, 120);
            if (conversationPanel != null) conversationPanel.scheduleReload();
        }
    };
    private final AtomicInteger contactVersion = new AtomicInteger();
    private final ContentObserver contactChanges = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            contactVersion.incrementAndGet();
            changes.onChange(selfChange);
        }
    };
    private final BroadcastReceiver clockChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { changes.onChange(false); }
    };
    // Accessed only by the read worker.
    private Map<String, String> cachedContacts;
    private int cachedContactVersion = -1;

    private ListView list;
    private TextView empty;
    private InboxAdapter adapter;
    private FrameLayout screenHost;
    private LinearLayout inbox;
    private ComposePanel composePanel;
    private SearchPanel searchPanel;
    private SpamPanel spamPanel;
    private ConversationPanel conversationPanel;
    private boolean smsObserversRegistered;
    private boolean dark;
    private boolean persian;
    private boolean reported;
    private boolean active;
    private boolean fetching;
    private boolean refreshPending;
    private boolean scrolling;
    private boolean servicesRequested;
    private boolean workspaceRequested;
    private boolean opening;
    private Intent pendingNotification;
    private FrameLayout pendingAction;
    private View openingIndicator;
    private CharSequence pendingDescription;
    private final Runnable resetOpening = this::clearOpening;
    private List<Row> waiting;
    private int foreground;
    private int secondary;
    private int accent;
    private float density;
    private float fontScale;
    private int theme = -1;
    private int textSize = -1;
    private int calendarChoice = -1;
    private Locale locale;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent launch = getIntent();
        boolean notification = isNotification(launch);
        // Both launcher aliases can bring the same task forward, including after an icon change.
        // A launcher intent added above the existing task must leave its current screen in place.
        if (!notification && !isTaskRoot()) {
            finish();
            return;
        }

        if (notification && state == null) pendingNotification = launch;
        if (launch.getComponent() != null && getClass().getName().equals(launch.getComponent().getClassName())
                && launch.getBooleanExtra(PREFIX + "RESTART_FULL_UI", false)) {
            launch.removeExtra(PREFIX + "RESTART_FULL_UI");
            launchFullUi();
        }
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        readAppearance();
        active = true;
        load();
        createView();
    }

    private boolean isNotification(Intent intent) {
        // The launcher aliases are exported. Only the explicit private target accepts this action.
        return intent != null && OPEN_NOTIFICATION.equals(intent.getAction()) && intent.getComponent() != null
                && getClass().getName().equals(intent.getComponent().getClassName());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (isNotification(intent)) pendingNotification = intent;
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingNotification == null) return;
        Intent notification = pendingNotification;
        pendingNotification = null;
        clearOpening();
        if (conversationPanel != null) closeConversation();
        if (searchPanel != null) closeSearch();
        if (composePanel != null) closeCompose();
        if (spamPanel != null) closeSpam();

        if (notification.getBooleanExtra(PREFIX + "OPEN_SPAM_TAB", false)) {
            showSpam();
        } else {
            long thread = notification.getLongExtra(PREFIX + "THREAD_ID", 0);
            if (thread <= 0 || !hasSmsAccess()) return;
            String address = notification.getStringExtra(PREFIX + "ADDRESS");
            String name = notification.getStringExtra(PREFIX + "NAME");
            if (address == null) address = "";
            if (TextUtils.isEmpty(name)) name = address.isEmpty() ? words("Unknown sender", "فرستندهٔ ناشناس") : address;
            openConversation(thread, address, name, 0, 0);
        }
    }

    @SuppressWarnings("deprecation") // Android 6 has no LocaleList. The settings are written by the full app process.
    private boolean readAppearance() {
        SharedPreferences settings = getSharedPreferences("gheychi_restart_settings", MODE_MULTI_PROCESS);
        int selectedTheme = settings.getInt("app_theme_v1", 0);
        int selectedSize = settings.getInt("app_text_size_v1", 1);
        int selectedCalendar = settings.getInt("app_calendar_v1", 0);
        boolean night = selectedTheme == 2 || (selectedTheme == 0 && (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        String language = settings.getString("app_language_v1", "");
        Locale selectedLocale = language.isEmpty() ? getResources().getConfiguration().locale
                : ("fa".equals(language) ? new Locale("fa", "IR") : Locale.US);
        if (selectedLocale == null) {
            selectedLocale = Locale.getDefault();
        }
        float scale = getResources().getConfiguration().fontScale;
        if (selectedTheme == theme && selectedSize == textSize && selectedCalendar == calendarChoice && selectedLocale.equals(locale)
                && night == dark && scale == fontScale) return false;

        theme = selectedTheme;
        textSize = selectedSize;
        calendarChoice = selectedCalendar;
        locale = selectedLocale;
        dark = night;
        fontScale = scale;
        persian = "fa".equals(locale.getLanguage());
        density = getResources().getDisplayMetrics().density;
        foreground = dark ? 0xfff1f3f5 : 0xff202124;
        secondary = dark ? 0xffb8bec6 : 0xff60656c;
        accent = dark ? 0xff98e1d0 : 0xff176555;
        return true;
    }

    private void createView() {
        disposePanels();
        int background = dark ? 0xff121212 : 0xfff1f3f4;
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(dark ? background : 0xff202421);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = new LinearLayout(this);
        inbox = root;
        composePanel = null;
        searchPanel = null;
        spamPanel = null;
        conversationPanel = null;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(background);
        root.setLayoutDirection(persian ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPaddingRelative(dp(16), 0, dp(4), 0);
        TextView title = label(words("Gheychi Lite", "قیچی لایت"), 18, foreground);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        toolbar.addView(actions, new LinearLayout.LayoutParams(-2, -1));

        LinearLayout full = new LinearLayout(this);
        full.setGravity(Gravity.CENTER);
        full.setPadding(dp(8), 0, dp(8), 0);
        full.addView(actionIcon("ic_inbox_full"), new LinearLayout.LayoutParams(dp(24), dp(24)));
        String fullLabel = words("Full UI", "رابط کامل");
        TextView fullText = label(fullLabel, 14, accent);
        fullText.setSingleLine(true);
        fullText.setMaxWidth(dp(105));
        fullText.setEllipsize(TextUtils.TruncateAt.END);
        fullText.setPadding(dp(5), 0, 0, 0);
        full.addView(fullText, new LinearLayout.LayoutParams(-2, -2));
        addAction(actions, full, -2, -1, fullLabel, this::launchFullUi, true);

        addAction(actions, actionIcon("ic_inbox_spam"), dp(24), dp(24), words("Spam", "هرزنامه"), this::showSpam, false);
        addAction(actions, actionIcon("ic_inbox_compose"), dp(24), dp(24),
                words("New message", "پیام جدید"), this::showCompose, false);
        addAction(actions, actionIcon("ic_inbox_search"), dp(24), dp(24),
                words("Search", "جستجو"), this::showSearch, false);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(54)));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(dark ? 0xff1e1f22 : 0xffffffff);
        list = new ListView(this);
        list.setDivider(null);
        list.setChoiceMode(ListView.CHOICE_MODE_NONE);
        list.setVerticalScrollBarEnabled(false);
        list.setCacheColorHint(android.graphics.Color.TRANSPARENT);
        adapter = new InboxAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, item, index, id) -> {
            if (index < adapter.getCount() && adapter.getItemId(index) == id) {
                Row row = adapter.getItem(index);
                openConversation(row.id, row.address, row.name, 0, 0);
            }
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                scrolling = state != SCROLL_STATE_IDLE;
                if (!scrolling && waiting != null) {
                    List<Row> rows = waiting;
                    waiting = null;
                    show(rows);
                }
                if (!scrolling && reported && !workspaceRequested) {
                    main.removeCallbacks(warmWorkspace);
                    main.postDelayed(warmWorkspace, 300);
                }
            }

            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        empty = label("", 15, secondary);
        empty.setGravity(Gravity.CENTER);
        frame.addView(list, new android.widget.FrameLayout.LayoutParams(-1, -1));
        frame.addView(empty, new android.widget.FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        screenHost = new FrameLayout(this);
        screenHost.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screenHost);
    }

    private ImageView actionIcon(String name) {
        ImageView icon = new ImageView(this);
        MessagePanel.applyIcon(icon, name, accent);
        return icon;
    }

    private void addAction(LinearLayout toolbar, View content, int width, int height, String description,
                           Runnable action, boolean opensFullUi) {
        FrameLayout button = new FrameLayout(this);
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.addView(content, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        button.setMinimumWidth(dp(48));
        android.util.TypedValue attr = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
            button.setBackgroundResource(attr.resourceId);
        }
        button.setFocusable(true);
        button.setContentDescription(description);
        if (!opensFullUi) {
            button.setOnClickListener(view -> action.run());
        } else {
            ProgressBar indicator = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            indicator.setIndeterminate(true);
            indicator.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
            indicator.setVisibility(View.INVISIBLE);
            indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams progress = new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM);
            progress.setMargins(dp(7), 0, dp(7), dp(3));
            button.addView(indicator, progress);
            button.setOnClickListener(view -> {
                if (opening) return;
                opening = true;
                pendingAction = button;
                openingIndicator = indicator;
                pendingDescription = description;
                indicator.setVisibility(View.VISIBLE);
                button.setSelected(true);
                button.setContentDescription(words("Opening ", "در حال باز کردن ") + description);
                // Draw the pressed state and indicator before handing off to the full interface.
                button.postOnAnimation(() -> button.postOnAnimation(() -> {
                    if (pendingAction == button && active && hasWindowFocus()) {
                        action.run();
                    } else {
                        clearOpening();
                    }
                }));
                main.postDelayed(resetOpening, 10_000);
            });
        }
        toolbar.addView(button, new LinearLayout.LayoutParams(-2, dp(48)));
    }

    private void clearOpening() {
        main.removeCallbacks(resetOpening);
        opening = false;
        if (pendingAction == null) return;
        openingIndicator.setVisibility(View.INVISIBLE);
        pendingAction.setSelected(false);
        pendingAction.setContentDescription(pendingDescription);
        openingIndicator = null;
        pendingAction = null;
        pendingDescription = null;
    }

    private void showCompose() {
        if (opening || composePanel != null) return;
        composePanel = new ComposePanel(this, screenWorker, adapter.rows, dark, persian, foreground, secondary, accent,
                this::closeCompose, this::openRecipient);
        screenHost.addView(composePanel, new FrameLayout.LayoutParams(-1, -1));
        inbox.setVisibility(View.GONE);
        composePanel.requestFocus();
    }

    private void closeCompose() {
        if (composePanel == null) return;
        composePanel.hideKeyboard();
        composePanel.dispose();
        screenHost.removeView(composePanel);
        composePanel = null;
        inbox.setVisibility(View.VISIBLE);
    }

    private void openRecipient(String address) {
        String key = contactKey(address);
        Row match = null;
        for (Row row : adapter.rows) {
            if (contactKey(row.address).equals(key)) {
                match = row;
                break;
            }
        }
        closeCompose();
        openConversation(match == null ? 0 : match.id, address, match == null ? address : match.name,
                0, 0);
    }

    private void showSearch() {
        if (opening || searchPanel != null || conversationPanel != null) return;
        searchPanel = new SearchPanel(this, screenWorker, () -> adapter.rows, dark, persian, locale, calendarChoice,
                foreground, secondary, accent, this::closeSearch, this::openConversation);
        screenHost.addView(searchPanel, new FrameLayout.LayoutParams(-1, -1));
        inbox.setVisibility(View.GONE);
        searchPanel.focusSearch();
    }

    private void closeSearch() {
        searchPanel.hideKeyboard();
        searchPanel.dispose();
        screenHost.removeView(searchPanel);
        searchPanel = null;
        inbox.setVisibility(View.VISIBLE);
    }

    private void showSpam() {
        if (opening || spamPanel != null) return;
        spamPanel = new SpamPanel(this, screenWorker, dark, persian, messageDates(), foreground, secondary, accent,
                this::closeSpam);
        screenHost.addView(spamPanel, new FrameLayout.LayoutParams(-1, -1));
        inbox.setVisibility(View.GONE);
        spamPanel.requestFocus();
    }

    private void closeSpam() {
        spamPanel.dispose();
        screenHost.removeView(spamPanel);
        spamPanel = null;
        inbox.setVisibility(View.VISIBLE);
    }

    private void openConversation(long thread, String address, String name, long id, long date) {
        if (opening || conversationPanel != null) return;
        conversationPanel = new ConversationPanel(this, screenWorker, chatCommands, thread, address, name,
                id, date, dark, persian, messageDates(), foreground, secondary, accent,
                this::closeConversation, this::requestSmsSetup);
        screenHost.addView(conversationPanel, new FrameLayout.LayoutParams(-1, -1));
        if (searchPanel != null) searchPanel.setVisibility(View.GONE);
        inbox.setVisibility(View.GONE);
        conversationPanel.requestFocus();
    }

    private void closeConversation() {
        conversationPanel.hideKeyboard();
        conversationPanel.dispose();
        screenHost.removeView(conversationPanel);
        conversationPanel = null;
        if (searchPanel != null) searchPanel.setVisibility(View.VISIBLE);
        else inbox.setVisibility(View.VISIBLE);
    }

    private void requestSmsSetup() {
        if (!getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this))) {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.app.role.RoleManager roles = getSystemService(android.app.role.RoleManager.class);
                if (roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_SMS)) {
                    startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_SMS), 7402);
                }
            } else {
                Intent role = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
                role.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
                startActivityForResult(role, 7402);
            }
            return;
        }
        if (!hasSmsAccess()) requestPermissions(new String[]{Manifest.permission.READ_SMS}, 7403);
        else load();
    }

    private void observeSms() {
        if (!hasSmsAccess() || smsObserversRegistered) return;
        try {
            getContentResolver().registerContentObserver(Telephony.Sms.CONTENT_URI, true, changes);
            getContentResolver().registerContentObserver(CONVERSATIONS, true, changes);
            smsObserversRegistered = true;
        } catch (SecurityException ignored) {
            getContentResolver().unregisterContentObserver(changes);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 7402 && result == RESULT_OK) requestSmsSetup();
    }

    @Override protected void onStart() {
        super.onStart();
        if (isFinishing()) return;
        active = true;
        if (readAppearance()) createView();
        if (composePanel != null) composePanel.refreshContacts();
        if (conversationPanel != null) {
            conversationPanel.onActive();
            conversationPanel.setSpamActive(true);
        }
        IntentFilter clockFilter = new IntentFilter(Intent.ACTION_DATE_CHANGED);
        clockFilter.addAction(Intent.ACTION_TIME_CHANGED);
        clockFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(clockChanges, clockFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(clockChanges, clockFilter);
        }
        observeSms();
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            try {
                getContentResolver().registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, contactChanges);
            } catch (SecurityException ignored) {
                // Contacts can be revoked while resuming.
            }
        }
        if (!fetching) {
            load();
        }
    }

    @Override protected void onStop() {
        active = false;
        servicesRequested = false;
        if (conversationPanel != null) {
            conversationPanel.saveDraft();
            conversationPanel.setSpamActive(false);
        }
        clearOpening();
        workspaceRequested = false;
        waiting = null;
        scrolling = false;
        getContentResolver().unregisterContentObserver(changes);
        smsObserversRegistered = false;
        getContentResolver().unregisterContentObserver(contactChanges);
        unregisterReceiver(clockChanges);
        contactVersion.incrementAndGet();
        main.removeCallbacks(reload);
        main.removeCallbacks(warmWorkspace);
        super.onStop();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == ComposePanel.CONTACTS_PERMISSION_REQUEST && composePanel != null) {
            contactVersion.incrementAndGet();
            composePanel.refreshContacts();
        }
        if (requestCode == ConversationPanel.SIM_PERMISSION_REQUEST && conversationPanel != null)
            conversationPanel.readState();
        if (requestCode == 7403) {
            observeSms();
            load();
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        main.removeCallbacks(warmWorkspace);
        if (focused && reported) {
            clearOpening();
            prepareServices();
            main.postDelayed(warmWorkspace, 650);
        }
        if (focused && conversationPanel != null) conversationPanel.onActive();
    }

    private void prepareWorkspace() {
        if (!active || !hasWindowFocus() || scrolling || workspaceRequested
                || composePanel != null || searchPanel != null || spamPanel != null || conversationPanel != null) return;
        workspaceRequested = true;
        requestPreparation("prepare_ui");
    }

    private void prepareServices() {
        if (!active || servicesRequested) return;
        servicesRequested = true;
        requestPreparation("prepare_services");
    }

    private void requestPreparation(String method) {
        Context context = getApplicationContext();
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try {
                context.getContentResolver().call(UI_WARMUP, method, null, null);
            } catch (RuntimeException failure) {
                // The selected screen can initialize itself if the process was reclaimed.
                android.util.Log.w("GheychiInbox", "Workspace preloading unavailable");
            }
        }, "Gheychi workspace").start();
    }

    @Override protected void onDestroy() {
        disposePanels();
        worker.shutdownNow();
        screenWorker.shutdown();
        chatCommands.shutdown();
        super.onDestroy();
    }

    private void disposePanels() {
        if (composePanel != null) composePanel.dispose();
        if (searchPanel != null) searchPanel.dispose();
        if (spamPanel != null) spamPanel.dispose();
        if (conversationPanel != null) conversationPanel.dispose();
    }

    @Override public void onBackPressed() {
        if (opening) {
            clearOpening();
            return;
        }
        if (conversationPanel != null) {
            if (!conversationPanel.closeSpam()) closeConversation();
            return;
        }
        if (searchPanel != null) {
            closeSearch();
            return;
        }
        if (spamPanel != null) {
            closeSpam();
            return;
        }
        if (composePanel != null) {
            closeCompose();
            return;
        }
        moveTaskToBack(true);
    }

    private boolean hasSmsAccess() {
        return checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    protected List<Row> readRows() {
        if (!hasSmsAccess()) {
            return null;
        }

        ContentResolver resolver = getContentResolver();
        Map<Long, String> addresses = new HashMap<>();
        try (Cursor cursor = resolver.query(ADDRESSES, ADDRESS_FIELDS, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    addresses.put(cursor.getLong(0), cursor.getString(1));
                }
            }
        }
        Map<String, String> contacts = readContacts(resolver);
        SharedPreferences preferences = getSharedPreferences(
                getPackageName() + ".microsoft.maui.essentials.preferences", MODE_MULTI_PROCESS);
        Set<String> archives = new HashSet<>(Arrays.asList(preferences.getString("archived_threads_v1", "").split(",")));
        String[] pinned = preferences.getString("pinned_threads_v1", "").split(",");
        List<Row> rows = new ArrayList<>();
        try (Cursor cursor = resolver.query(CONVERSATIONS, null, null, null, "date DESC")) {
            if (cursor == null) {
                return null;
            }
            int idIndex = cursor.getColumnIndexOrThrow("_id");
            int dateIndex = cursor.getColumnIndexOrThrow("date");
            int recipientsIndex = cursor.getColumnIndexOrThrow("recipient_ids");
            int snippetIndex = cursor.getColumnIndexOrThrow("snippet");
            int readIndex = cursor.getColumnIndexOrThrow("read");
            int countIndex = cursor.getColumnIndexOrThrow("message_count");
            int errorIndex = cursor.getColumnIndex("error");
            while (cursor.moveToNext()) {
                long id = cursor.getLong(idIndex);
                if (id <= 0 || cursor.getInt(countIndex) <= 0 || archives.contains(Long.toString(id))) {
                    continue;
                }
                String recipient = cursor.getString(recipientsIndex);
                String address = readAddress(addresses, recipient);
                if (TextUtils.isEmpty(address)) address = readLatestAddress(resolver, id);
                String lookup = contactKey(address);
                String name = contacts.get(lookup);
                String snippet = oneLine(cursor.getString(snippetIndex));
                if (TextUtils.isEmpty(name)) {
                    name = address.isEmpty() ? words("Unknown sender", "فرستندهٔ ناشناس") : address;
                }
                rows.add(new Row(id, address, name, snippet,
                        cursor.getLong(dateIndex), cursor.getInt(readIndex) == 0,
                        errorIndex >= 0 && cursor.getInt(errorIndex) != 0));
            }
        }
        Map<Long, Integer> rank = new HashMap<>();
        for (int index = 0; index < pinned.length; index++) {
            if (pinned[index].isEmpty()) continue;
            try {
                long id = Long.parseLong(pinned[index]);
                if (!rank.containsKey(id)) rank.put(id, index);
            } catch (NumberFormatException ignored) { }
        }
        Collections.sort(rows, (left, right) -> {
            Integer leftRank = rank.get(left.id);
            Integer rightRank = rank.get(right.id);
            int order = Integer.compare(leftRank == null ? Integer.MAX_VALUE : leftRank,
                    rightRank == null ? Integer.MAX_VALUE : rightRank);
            if (order != 0) return order;
            order = Long.compare(right.date, left.date);
            return order != 0 ? order : Long.compare(right.id, left.id);
        });
        return rows;
    }

    private static String readLatestAddress(ContentResolver resolver, long threadId) {
        try (Cursor cursor = resolver.query(Telephony.Sms.CONTENT_URI, new String[] {"address"},
                "thread_id = ?", new String[] {Long.toString(threadId)}, "date DESC, _id DESC")) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            }
        }
        return "";
    }

    private static String readAddress(Map<Long, String> addresses, String recipient) {
        if (recipient == null || recipient.isEmpty()) {
            return null;
        }
        int next = recipient.indexOf(' ');
        try {
            return addresses.get(Long.parseLong(next < 0 ? recipient : recipient.substring(0, next)));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private Map<String, String> readContacts(ContentResolver resolver) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            cachedContacts = null;
            return java.util.Collections.emptyMap();
        }
        int version = contactVersion.get();
        if (cachedContacts != null && cachedContactVersion == version) return cachedContacts;
        Map<String, String> names = new HashMap<>();
        try (Cursor cursor = resolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                CONTACT_FIELDS, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String number = cursor.getString(0);
                    String key = contactKey(TextUtils.isEmpty(number) ? cursor.getString(1) : number);
                    if (!key.isEmpty()) names.put(key, cursor.getString(2));
                }
            }
        } catch (SecurityException ignored) {
            // Reading the inbox does not require contacts access.
        }
        cachedContacts = names;
        cachedContactVersion = version;
        return names;
    }

    private static String contactKey(String number) {
        if (number == null) {
            return "";
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < number.length(); i++) {
            int value = Character.digit(number.charAt(i), 10);
            if (value >= 0) {
                digits.append((char) ('0' + value));
            } else if (Character.isLetter(number.charAt(i))) {
                return number;
            }
        }
        if (digits.length() == 12 && digits.indexOf("98") == 0) {
            return digits.substring(2);
        }
        if (digits.length() == 11 && digits.charAt(0) == '0') {
            return digits.substring(1);
        }
        return digits.toString();
    }

    private static String oneLine(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\n', ' ').replace('\r', ' ');
    }

    private void load() {
        if (!active) {
            return;
        }
        if (fetching) {
            refreshPending = true;
            return;
        }
        fetching = true;
        Locale displayLocale = locale;
        int displayCalendar = calendarChoice;
        worker.execute(() -> {
            List<Row> rows;
            try {
                rows = readRows();
                if (rows != null) {
                    MessageDates dates = new MessageDates(this, displayLocale, displayCalendar);
                    java.util.Calendar calendar = java.util.Calendar.getInstance();
                    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0);
                    calendar.set(java.util.Calendar.MINUTE, 0);
                    calendar.set(java.util.Calendar.SECOND, 0);
                    calendar.set(java.util.Calendar.MILLISECOND, 0);
                    long today = calendar.getTimeInMillis();
                    calendar.add(java.util.Calendar.DAY_OF_YEAR, 1);
                    long tomorrow = calendar.getTimeInMillis();
                    for (Row row : rows) {
                        row.displayDate = dates.inbox(row.date, today <= row.date && row.date < tomorrow);
                    }
                }
            } catch (RuntimeException unreadable) {
                android.util.Log.w("GheychiInbox", "Could not read the conversation provider: "
                        + unreadable.getClass().getSimpleName());
                rows = null;
            }
            List<Row> result = rows;
            main.post(() -> onLoaded(result));
        });
    }

    private MessageDates messageDates() {
        return new MessageDates(this, locale, calendarChoice);
    }

    private void onLoaded(List<Row> rows) {
        fetching = false;
        if (!active) {
            return;
        }
        if (rows == null) {
            empty.setText(words("Set up Gheychi Lite", "راه‌اندازی قیچی لایت"));
            empty.setOnClickListener(view -> requestSmsSetup());
        } else if (scrolling) {
            waiting = rows;
        } else {
            show(rows);
        }
        if (refreshPending) {
            refreshPending = false;
            load();
        }
    }

    private void show(List<Row> rows) {
        empty.setText(words("No conversations", "گفتگوها خالی است"));
        empty.setOnClickListener(null);
        if (!rows.equals(adapter.rows)) {
            int first = list.getFirstVisiblePosition();
            View child = list.getChildAt(0);
            int top = child == null ? 0 : child.getTop();
            long anchor = first > 0 && first < adapter.rows.size() ? adapter.rows.get(first).id : -1;
            adapter.rows = rows;
            adapter.notifyDataSetChanged();
            if (composePanel != null) composePanel.updateRecent(rows);
            if (anchor > 0) {
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).id == anchor) {
                        list.setSelectionFromTop(i, top);
                        break;
                    }
                }
            }
        }
        if (!reported) {
            reported = true;
            View root = list.getParent() instanceof View ? (View) list.getParent() : list;
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    root.post(() -> {
                        reportFullyDrawn();
                        if (hasWindowFocus()) {
                            prepareServices();
                            main.postDelayed(warmWorkspace, 650);
                        }
                    });
                    return true;
                }
            });
        }
    }

    private void launchFullUi() {
        main.removeCallbacks(warmWorkspace);
        Intent intent = new Intent().setClassName(getPackageName(), PREFIX + "MainActivity");
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(PREFIX + "INBOX_DESTINATION", "full");
        try {
            startActivity(intent);
            overridePendingTransition(0, 0);
        } catch (android.content.ActivityNotFoundException unavailable) {
            clearOpening();
            android.widget.Toast.makeText(this, words("Couldn't open Full UI", "رابط کامل باز نشد"),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private String words(String english, String farsi) {
        return persian ? farsi : english;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    private TextView label(String text, int size, int color) {
        TextView label = new TextView(this);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setText(text);
        return label;
    }

    protected static final class Row {
        final long id;
        final String address;
        final String name;
        final String snippet;
        final long date;
        final boolean unread;
        final boolean failed;
        String displayDate;

        Row(long id, String address, String name, String snippet, long date, boolean unread, boolean failed) {
            this.id = id;
            this.address = address;
            this.name = name;
            this.snippet = snippet;
            this.date = date;
            this.unread = unread;
            this.failed = failed;
        }

        @Override public boolean equals(Object value) {
            if (!(value instanceof Row)) return false;
            Row other = (Row) value;
            return id == other.id && date == other.date && unread == other.unread && failed == other.failed
                    && address.equals(other.address) && name.equals(other.name)
                    && snippet.equals(other.snippet) && TextUtils.equals(displayDate, other.displayDate);
        }

        @Override public int hashCode() {
            return (int) (id ^ (id >>> 32));
        }
    }

    private final class InboxAdapter extends BaseAdapter {
        private List<Row> rows = java.util.Collections.emptyList();

        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return rows.get(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View reusable, ViewGroup parent) {
            ConversationRow view = reusable instanceof ConversationRow
                    ? (ConversationRow) reusable : new ConversationRow();
            Row row = getItem(position);
            view.name.setText(row.name);
            view.name.setTypeface(row.unread ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
            view.snippet.setText(row.snippet);
            view.snippet.setTextColor(row.failed ? 0xffb83b3b : secondary);
            view.time.setText(row.displayDate);
            return view;
        }
    }

    private final class ConversationRow extends ViewGroup {
        final TextView name;
        final TextView snippet;
        final TextView time;
        private final int edge = dp(16);
        private final int gap = dp(10);
        private final float textFactor = textSize == 0 ? .9f : textSize == 2 ? 1.12f : textSize == 3 ? 1.25f : 1f;
        private final int rowHeight = dp(Math.max(61, Math.round(61 * textFactor * fontScale)));

        ConversationRow() {
            super(InboxActivity.this);
            setLayoutParams(new AbsListView.LayoutParams(-1, rowHeight));
            name = rowText(16, foreground);
            time = rowText(11, secondary);
            time.setSingleLine(false);
            time.setMaxLines(2);
            time.setHorizontallyScrolling(true);
            time.setGravity(Gravity.END);
            time.setTextDirection(persian ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
            snippet = rowText(14, secondary);
            addView(name);
            addView(time);
            addView(snippet);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = rowHeight;
            int available = Math.max(0, width - 2 * edge);
            int rowHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST);
            time.measure(MeasureSpec.makeMeasureSpec(available / 2, MeasureSpec.AT_MOST), rowHeight);
            int contentWidth = Math.max(0, available - gap - time.getMeasuredWidth());
            int content = MeasureSpec.makeMeasureSpec(contentWidth, MeasureSpec.EXACTLY);
            name.measure(content, rowHeight);
            snippet.measure(content, rowHeight);
            setMeasuredDimension(width, resolveSize(height, heightSpec));
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int width = right - left;
            int lineGap = dp(3);
            int textHeight = name.getMeasuredHeight() + lineGap + snippet.getMeasuredHeight();
            int center = (bottom - top) / 2;
            int start = Math.max(0, center - textHeight / 2);
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            place(name, rtl ? width - edge - name.getMeasuredWidth() : edge, start);
            place(time, rtl ? edge : width - edge - time.getMeasuredWidth(),
                    Math.max(0, center - time.getMeasuredHeight() / 2));
            place(snippet, rtl ? width - edge - snippet.getMeasuredWidth() : edge,
                    start + name.getMeasuredHeight() + lineGap);
        }

        private void place(View view, int left, int top) {
            view.layout(left, top, left + view.getMeasuredWidth(), top + view.getMeasuredHeight());
        }

        private TextView rowText(int size, int color) {
            TextView text = label("", size, color);
            text.setTextSize(size * textFactor);
            text.setSingleLine(true);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setIncludeFontPadding(false);
            text.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            return text;
        }
    }
}
