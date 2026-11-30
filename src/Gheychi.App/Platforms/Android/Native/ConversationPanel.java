package com.neuralstring.gheychilite;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.Telephony;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

final class ConversationPanel extends MessagePanel {
    private static final Uri SERVICES = Uri.parse("content://com.neuralstring.gheychilite.managed-services");
    private static final Uri SPAM_CHANGES = Uri.withAppendedPath(SERVICES, "spam");
    static final int SIM_PERMISSION_REQUEST = 7404;
    private static final int CODE_BATCH = 12;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Executor reader;
    private final Executor commands;
    private final String name;
    private final String address;
    private final ListView list;
    private final EditText input;
    private final ImageButton send;
    private final Button setupSms;
    private final LinearLayout composer;
    private final Button sim;
    private final Button older;
    private final Button latest;
    private final TextView state;
    private final Rows adapter = new Rows();
    private final LruCache<Long, String> codes = new LruCache<>(240);
    private final Runnable detectCodes = this::detectVisibleCodes;
    private final Runnable reload = () -> read(false);
    private final Runnable save = this::saveDraft;
    private final MessageDates dates;
    private final Button spamButton;
    private final ListView spamList;
    private final Button olderSpam;
    private final TextView spamStatus;
    private final SpamRows spamRows = new SpamRows();
    private final HashSet<Long> spamSeen = new HashSet<>();
    private final Runnable refreshSpam = () -> loadSpam(false);
    private final ContentObserver spamChanges = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            if (!closed) {
                main.removeCallbacks(refreshSpam);
                main.postDelayed(refreshSpam, 80);
            }
        }
    };
    private boolean observingSpam;
    private boolean showingSpam;
    private boolean spamLoading;
    private int spamGeneration;
    private int unreadSpam;
    private long beforeSpam;
    private long beforeSpamId;
    private long thread;
    private long focusId;
    private long focusDate;
    private int incomingSim = -1;
    private int chosenSim;
    private int draftSim;
    private int preferredSim;
    private int[] sims;
    private int[] slots;
    private String[] carriers;
    private boolean simPermissionRequired;
    private boolean explicitSim;
    private boolean stateLoaded;
    private boolean stateLoading;
    private boolean simHistoryLoaded;
    private boolean loadingCodes;
    private boolean defaultSms;
    private boolean bindingDraft;
    private boolean draftDirty;
    private boolean sending;
    private boolean closed;
    private boolean dismissReadNotification = true;
    private long markedUnread;
    private int generation;

    ConversationPanel(Activity activity, Executor reader, Executor commands, long thread, String address, String name,
                      long focusId, long focusDate, boolean dark, boolean persian, MessageDates dates, int foreground,
                      int secondary, int accent, Runnable close, Runnable setup) {
        super(activity, dark, persian, foreground, secondary, accent);
        this.reader = reader;
        this.commands = commands;
        this.dates = dates;
        this.thread = thread;
        this.name = name;
        this.address = address;
        this.focusId = focusId;
        this.focusDate = focusDate;
        defaultSms = isDefault();
        LinearLayout header = header(close);
        TextView title = heading(name.isEmpty() ? address : name);
        title.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        header.addView(title, new LayoutParams(0, WRAP_CONTENT, 1));
        latest = button(words("Latest", "تازه‌ترین"));
        latest.setVisibility(focusId > 0 ? VISIBLE : GONE);
        latest.setOnClickListener(view -> {
            this.focusId = 0;
            simHistoryLoaded = false;
            updateSend();
            latest.setVisibility(GONE);
            adapter.rows.clear();
            adapter.notifyDataSetChanged();
            read(false);
        });
        header.addView(latest);
        spamButton = button("");
        spamButton.setAllCaps(false);
        spamButton.setOnClickListener(view -> toggleSpam());
        header.addView(spamButton, new LayoutParams(WRAP_CONTENT, dp(48)));
        updateSpamButton();
        older = button(words("Older messages", "پیام‌های قدیمی‌تر"));
        older.setVisibility(GONE);
        older.setOnClickListener(view -> read(true));
        addView(older, new LayoutParams(MATCH_PARENT, dp(44)));
        olderSpam = button(words("Older spam", "هرزنامه‌های قدیمی‌تر"));
        olderSpam.setVisibility(GONE);
        olderSpam.setOnClickListener(view -> loadSpam(true));
        addView(olderSpam, new LayoutParams(MATCH_PARENT, dp(44)));

        FrameLayout timeline = new FrameLayout(activity);
        timeline.setBackgroundColor(dark ? 0xff1e1f22 : 0xffffffff);
        list = new ListView(activity) {
            @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                boolean followLatest = height < oldHeight && !adapter.rows.isEmpty()
                        && getLastVisiblePosition() == adapter.rows.size() - 1;
                super.onSizeChanged(width, height, oldWidth, oldHeight);
                if (followLatest) setSelection(adapter.rows.size() - 1);
            }
        };
        list.setDivider(null);
        list.setPadding(0, dp(8), 0, dp(8));
        list.setClipToPadding(false);
        list.setStackFromBottom(true);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView list, int value) {}
            @Override public void onScroll(AbsListView list, int first, int visible, int total) {
                if (visible > 0) scheduleCodes();
            }
        });
        timeline.addView(list, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        state = label("", 14, secondary);
        state.setGravity(Gravity.CENTER);
        state.setPadding(dp(18), dp(8), dp(18), dp(8));
        timeline.addView(state, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER));
        spamList = new ListView(activity);
        spamList.setDivider(null);
        spamList.setPadding(0, dp(8), 0, dp(8));
        spamList.setClipToPadding(false);
        spamList.setStackFromBottom(true);
        spamList.setAdapter(spamRows);
        spamList.setVisibility(GONE);
        spamList.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView list, int value) {}
            @Override public void onScroll(android.widget.AbsListView list, int first, int visible, int total) {
                if (showingSpam && visible > 0) main.post(ConversationPanel.this::markVisibleSpam);
            }
        });
        timeline.addView(spamList, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        spamStatus = label("", 14, secondary);
        spamStatus.setGravity(Gravity.CENTER);
        spamStatus.setVisibility(GONE);
        timeline.addView(spamStatus, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER));
        addView(timeline, new LayoutParams(MATCH_PARENT, 0, 1));

        composer = new LinearLayout(activity);
        composer.setGravity(Gravity.BOTTOM);
        composer.setBaselineAligned(false);
        composer.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
        int editorFill = dark ? 0xff24262b : 0xffffffff;
        int editorBorder = dark ? 0xff3b3e46 : 0xffcdd3d8;
        input = editor(words("Text message", "پیامک"));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setMinHeight(dp(48));
        input.setMaxLines(4);
        input.setPaddingRelative(dp(14), dp(10), dp(14), dp(10));
        input.setBackgroundTintList(null);
        input.setBackground(surface(editorFill, 18, editorBorder));
        input.setOnFocusChangeListener((view, focused) ->
                input.setBackground(surface(editorFill, 18, focused ? accent : editorBorder)));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8000)});
        composer.addView(input, new LayoutParams(0, WRAP_CONTENT, 1));

        sim = button(words("SIM", "سیم‌کارت"));
        sim.setTextSize(12);
        sim.setTypeface(Typeface.DEFAULT_BOLD);
        sim.setSingleLine(true);
        sim.setMinWidth(dp(48));
        sim.setMinimumWidth(dp(48));
        sim.setPaddingRelative(dp(9), 0, dp(9), 0);
        sim.setBackground(touchSurface(dark ? 0xff2a3035 : 0xffe4ecec, 16, 0));
        sim.setContentDescription(words("Choose SIM", "انتخاب سیم‌کارت"));
        sim.setEnabled(false);
        sim.setOnClickListener(this::chooseSim);
        LayoutParams simSpace = new LayoutParams(WRAP_CONTENT, dp(48));
        simSpace.setMarginStart(dp(6));
        composer.addView(sim, simSpace);

        send = new ImageButton(activity, null, android.R.attr.borderlessButtonStyle);
        applyIcon(send, "ic_inbox_send", dark ? 0xff16332d : 0xffffffff);
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setContentDescription(words("Send", "ارسال"));
        send.setOnClickListener(view -> {
            if (simPermissionRequired && !explicitSim && incomingSim > 0) chooseSim(sim);
            else if (explicitSim && chosenSim > 0 && !hasSim(chosenSim)) chooseSim(sim);
            else send();
        });
        int sendColor = dark ? accent : 0xff206353;
        send.setBackground(touchSurface(sendColor, 24, 0));
        LayoutParams sendSpace = new LayoutParams(dp(48), dp(48));
        sendSpace.setMarginStart(dp(6));
        composer.addView(send, sendSpace);

        setupSms = button(words("Set up SMS", "تنظیم پیامک"));
        setupSms.setOnClickListener(view -> setup.run());
        composer.addView(setupSms, new LayoutParams(WRAP_CONTENT, dp(48)));
        addView(composer, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        updateSend();
        updateComposerVisibility();

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                updateSend();
                if (bindingDraft || closed) return;
                draftDirty = true;
                main.removeCallbacks(save);
                main.postDelayed(save, 350);
            }
            @Override public void afterTextChanged(Editable value) {}
        });

        if (thread > 0) read(false);
        else setState(words("New conversation", "گفتگوی جدید"), null);
        readState();
        setSpamActive(true);
    }

    void setSpamActive(boolean active) {
        if (active && !observingSpam && !closed && !address.isEmpty()) {
            activity.getContentResolver().registerContentObserver(SPAM_CHANGES, false, spamChanges);
            observingSpam = true;
            loadSpam(false);
        } else if (!active && observingSpam) {
            observingSpam = false;
            activity.getContentResolver().unregisterContentObserver(spamChanges);
            main.removeCallbacks(refreshSpam);
            ++spamGeneration;
        }
    }

    boolean closeSpam() {
        if (!showingSpam) return false;
        toggleSpam();
        return true;
    }

    void onActive() {
        if (closed) return;
        dismissReadNotification = true;
        defaultSms = isDefault();
        updateSend();
        if (!stateLoaded) readState();
        scheduleReload();
    }

    void scheduleReload() {
        if (closed || thread <= 0) return;
        main.removeCallbacks(reload);
        main.postDelayed(reload, 100);
    }

    void dispose() {
        closed = true;
        setSpamActive(false);
        if (!sending) saveDraft();
        main.removeCallbacksAndMessages(null);
    }

    void saveDraft() {
        if (!draftDirty || sending) return;
        draftDirty = false;
        String text = input.getText().toString();
        Bundle request = request();
        request.putString("text", text);
        commands.execute(() -> {
            try {
                activity.getContentResolver().call(SERVICES, "native_draft", null, request);
            } catch (RuntimeException unavailable) {
                main.post(() -> {
                    if (!closed) draftDirty = true;
                });
            }
        });
    }

    void readState() {
        if (stateLoading || closed) return;
        stateLoading = true;
        Bundle request = request();
        commands.execute(() -> {
            Bundle response;
            try {
                response = activity.getContentResolver().call(SERVICES, "native_conversation", null, request);
            } catch (RuntimeException unavailable) {
                response = null;
            }
            Bundle data = response;
            main.post(() -> {
                stateLoading = false;
                if (closed) return;
                if (data != null) {
                    long resolved = data.getLong("thread");
                    if (thread <= 0 && resolved > 0) {
                        thread = resolved;
                        read(false);
                    }
                    sims = data.getIntArray("ids");
                    slots = data.getIntArray("slots");
                    carriers = data.getStringArray("carriers");
                    simPermissionRequired = data.getBoolean("sim_permission");
                    preferredSim = data.getInt("default");
                    if (!stateLoaded) {
                        draftSim = data.getInt("draft_subscription");
                        explicitSim = data.getBoolean("explicit_subscription");
                        if (explicitSim) chosenSim = draftSim;
                    }
                    if (!draftDirty && input.length() == 0 && data.containsKey("draft")) {
                        bindingDraft = true;
                        input.setText(data.getString("draft", ""));
                        input.setSelection(input.length());
                        bindingDraft = false;
                    }
                }
                stateLoaded = data != null;
                updateSim();
                refreshSimMetadata(list);
                refreshSimMetadata(spamList);
                updateSend();
            });
        });
    }

    private Bundle request() {
        Bundle request = new Bundle();
        request.putLong("thread", thread);
        request.putString("address", address);
        request.putString("name", name);
        request.putInt("subscription", sendingSim());
        request.putBoolean("explicit_subscription", explicitSim);
        return request;
    }

    private int simSlot(int id) {
        if (id > 0 && sims != null && slots != null && sims.length == slots.length) {
            for (int index = 0; index < sims.length; index++)
                if (sims[index] == id) return slots[index];
        }
        return -1;
    }

    private boolean hasSim(int id) {
        return simSlot(id) > 0;
    }

    private int sendingSim() {
        if (explicitSim) return chosenSim;
        if (hasSim(incomingSim)) return incomingSim;
        if (hasSim(draftSim)) return draftSim;
        if (hasSim(preferredSim)) return preferredSim;
        return sims != null && sims.length == 1 ? sims[0] : 0;
    }

    private String simLabel(int slot) {
        return words("SIM ", "سیم ") + slot;
    }

    private void chooseSim(View anchor) {
        if (!stateLoaded) {
            readState();
            return;
        }
        PopupMenu menu = new PopupMenu(activity, anchor);
        if (simPermissionRequired) {
            menu.getMenu().add(words("Allow SIM access", "اجازهٔ دسترسی به سیم‌کارت")).setOnMenuItemClickListener(item -> {
                activity.requestPermissions(new String[]{android.Manifest.permission.READ_PHONE_STATE}, SIM_PERMISSION_REQUEST);
                return true;
            });
        }
        android.view.MenuItem automatic = menu.getMenu().add(words("Follow received message", "سیم‌کارت پیام دریافتی"));
        automatic.setCheckable(true);
        automatic.setChecked(!explicitSim);
        automatic.setOnMenuItemClickListener(item -> selectSim(-1));
        android.view.MenuItem system = menu.getMenu().add(words("System default", "پیش‌فرض دستگاه"));
        system.setCheckable(true);
        system.setChecked(explicitSim && chosenSim == 0);
        system.setOnMenuItemClickListener(item -> selectSim(0));
        if (sims != null && slots != null && sims.length == slots.length) {
            for (int index = 0; index < sims.length; index++) {
                int selected = sims[index];
                String carrier = carriers == null || carriers.length <= index ? "" : carriers[index];
                String name = simLabel(slots[index]) + (carrier.isEmpty() ? "" : " · " + carrier);
                android.view.MenuItem option = menu.getMenu().add(name);
                option.setCheckable(true);
                option.setChecked(explicitSim && chosenSim == selected);
                option.setOnMenuItemClickListener(item -> selectSim(selected));
            }
        }
        menu.show();
    }

    private boolean selectSim(int selected) {
        explicitSim = selected >= 0;
        chosenSim = Math.max(0, selected);
        draftSim = 0;
        updateSim();
        if (input.length() > 0) {
            draftDirty = true;
            saveDraft();
        }
        return true;
    }

    private void updateSim() {
        int slot = simSlot(sendingSim());
        String label = slot > 0 ? simLabel(slot)
                : explicitSim && chosenSim == 0 ? words("Default", "پیش‌فرض") : words("SIM", "سیم‌کارت");
        sim.setText(label);
        String description = words("Choose SIM", "انتخاب سیم‌کارت") + " · " + label;
        if (slot > 0 && !explicitSim && incomingSim == sendingSim())
            description += " · " + words("from received message", "از پیام دریافتی");
        sim.setContentDescription(description);
        sim.setEnabled(!sending);
    }

    private void refreshSimMetadata(ListView rows) {
        for (int index = 0; index < rows.getChildCount(); index++)
            ((Bubble) rows.getChildAt(index)).refreshSim();
    }

    private void updateComposerVisibility() {
        composer.setVisibility(!showingSpam && !ComposePanel.typedAddress(address).isEmpty() ? VISIBLE : GONE);
    }

    private boolean isDefault() {
        return activity.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(activity));
    }

    private void updateSend() {
        send.setVisibility(defaultSms ? VISIBLE : GONE);
        sim.setVisibility(defaultSms ? VISIBLE : GONE);
        setupSms.setVisibility(defaultSms ? GONE : VISIBLE);
        boolean enabled = defaultSms && !sending && stateLoaded && (thread <= 0 || simHistoryLoaded)
                && !input.getText().toString().trim().isEmpty();
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .42f);
    }

    private void send() {
        String text = input.getText().toString();
        if (!defaultSms || !send.isEnabled() || text.trim().isEmpty()) return;
        Bundle request = request();
        request.putString("text", text);
        sending = true;
        input.setEnabled(false);
        updateSim();
        updateSend();
        commands.execute(() -> {
            Bundle response;
            try {
                response = activity.getContentResolver().call(SERVICES, "native_send", null, request);
            } catch (RuntimeException unavailable) {
                response = null;
            }
            Bundle result = response;
            main.post(() -> {
                if (closed) return;
                sending = false;
                input.setEnabled(true);
                if (result != null && result.getBoolean("accepted")) {
                    draftDirty = false;
                    bindingDraft = true;
                    input.setText("");
                    bindingDraft = false;
                } else if (result != null && result.getBoolean("sim_unavailable")) {
                    android.widget.Toast.makeText(activity, words("That SIM is unavailable. Choose another SIM.",
                            "این سیم‌کارت در دسترس نیست. سیم‌کارت دیگری انتخاب کنید."), android.widget.Toast.LENGTH_LONG).show();
                    readState();
                } else {
                    android.widget.Toast.makeText(activity, words("Check the message status before trying again.",
                            "پیش از تلاش دوباره، وضعیت پیام را بررسی کنید."), android.widget.Toast.LENGTH_LONG).show();
                }
                if (result != null && result.getLong("thread") > 0 && thread <= 0) {
                    thread = result.getLong("thread");
                    simHistoryLoaded = false;
                }
                updateSim();
                updateSend();
                scheduleReload();
            });
        });
    }

    private void read(boolean append) {
        if (closed || thread <= 0) return;
        int token = ++generation;
        long selected = thread;
        long target = focusId;
        long limitDate = focusDate;
        SmsRows after = append && !adapter.rows.isEmpty() ? adapter.rows.get(0) : null;
        int limit = append || adapter.rows.size() <= SmsRows.PAGE_SIZE ? SmsRows.PAGE_SIZE
                : Math.min(adapter.rows.size(), 480);
        older.setEnabled(false);
        reader.execute(() -> {
            try {
                String filter = "thread_id = ? AND type != 3";
                String[] args = {Long.toString(selected)};
                if (after != null || target > 0) {
                    long date = after == null ? limitDate : after.date;
                    long id = after == null ? target : after.id - 1;
                    filter += " AND (date < ? OR (date = ? AND _id <= ?))";
                    args = new String[]{Long.toString(selected), Long.toString(date), Long.toString(date), Long.toString(id)};
                }
                List<SmsRows> rows = SmsRows.read(activity.getContentResolver(), filter, args, limit + 1,
                        new CancellationSignal());
                boolean more = rows.size() > limit;
                if (more) rows.remove(limit);
                int subscription = append ? -1 : replySubscription(rows, target, selected);
                Collections.reverse(rows);
                main.post(() -> {
                    if (closed || generation != token) return;
                    if (!append) {
                        incomingSim = subscription;
                        simHistoryLoaded = true;
                        updateSim();
                        updateSend();
                    }
                    showRows(rows, append, more);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    if (closed || generation != token) return;
                    older.setEnabled(true);
                    simHistoryLoaded = true;
                    updateSend();
                    if (adapter.rows.isEmpty())
                        setState(words("Messages unavailable. Tap to retry.", "پیام‌ها در دسترس نیستند. برای تلاش دوباره بزنید."),
                                () -> read(false));
                });
            }
        });
    }

    private int replySubscription(List<SmsRows> newestFirst, long target, long threadId) {
        for (SmsRows row : newestFirst) {
            if (row.type == 1 && (target == 0 || row.id == target)) return row.subscription;
        }
        try {
            return SmsRows.lastIncomingSubscription(activity.getContentResolver(), threadId);
        } catch (RuntimeException unavailable) {
            return -1;
        }
    }

    private void showRows(List<SmsRows> rows, boolean append, boolean hasOlder) {
        int previous = list.getFirstVisiblePosition();
        View first = list.getChildAt(0);
        int top = first == null ? 0 : first.getTop();
        boolean follow = list.getLastVisiblePosition() >= adapter.rows.size() - 1;
        if (append) adapter.rows.addAll(0, rows);
        else {
            adapter.rows.clear();
            adapter.rows.addAll(rows);
        }
        adapter.notifyDataSetChanged();
        older.setEnabled(true);
        older.setTag(hasOlder);
        older.setVisibility(!showingSpam && hasOlder ? VISIBLE : GONE);
        if (append && first != null) list.setSelectionFromTop(previous + rows.size(), top);
        else if (follow && !adapter.rows.isEmpty()) list.setSelection(adapter.rows.size() - 1);
        else if (first != null) list.setSelectionFromTop(previous, top);
        setState(adapter.rows.isEmpty() ? words("No messages yet", "هنوز پیامی وجود ندارد") : "", null);
        if (!append) markRead(rows);
        list.post(this::scheduleCodes);
    }

    private void markRead(List<SmsRows> rows) {
        if (showingSpam || focusId != 0 || !isShown() || !hasWindowFocus()) return;
        long through = 0;
        long unread = 0;
        for (SmsRows row : rows) {
            if (row.type != 1) continue;
            through = Math.max(through, row.id);
            if (row.unread) unread = Math.max(unread, row.id);
        }
        if (through == 0 || (!dismissReadNotification && unread <= markedUnread)) return;
        markedUnread = Math.max(markedUnread, unread);
        Bundle args = request();
        args.putLong("through", through);
        args.putBoolean("dismiss", dismissReadNotification);
        // Refreshes can arrive before the system has shown the fresh alert.
        dismissReadNotification = false;
        commands.execute(() -> callServices("native_message_read", args));
    }

    private void scheduleCodes() {
        if (closed || showingSpam || loadingCodes) return;
        main.removeCallbacks(detectCodes);
        main.postDelayed(detectCodes, 32);
    }

    private void detectVisibleCodes() {
        int first = list.getFirstVisiblePosition();
        int last = Math.min(list.getLastVisiblePosition() + 2, adapter.rows.size() - 1);
        ArrayList<SmsRows> candidates = new ArrayList<>(CODE_BATCH);
        for (int index = first; index >= 0 && index <= last && candidates.size() < CODE_BATCH; index++) {
            SmsRows row = adapter.rows.get(index);
            if (row.type == 1 && codes.get(row.id) == null) {
                if (row.body.length() < 4) codes.put(row.id, "");
                else candidates.add(row);
            }
        }
        if (candidates.isEmpty()) return;
        long[] ids = new long[candidates.size()];
        String[] bodies = new String[candidates.size()];
        for (int index = 0; index < candidates.size(); index++) {
            SmsRows row = candidates.get(index);
            ids[index] = row.id;
            bodies[index] = row.body.substring(0, Math.min(1000, row.body.length()));
        }
        Bundle args = new Bundle();
        args.putLongArray("ids", ids);
        args.putStringArray("bodies", bodies);
        loadingCodes = true;
        reader.execute(() -> {
            Bundle result = callServices("native_codes", args);
            main.post(() -> {
                if (closed) return;
                loadingCodes = false;
                if (result == null) return;
                for (long id : ids) codes.put(id, result.getString(Long.toString(id), ""));
                for (int index = 0; index < list.getChildCount(); index++) {
                    Bubble bubble = (Bubble) list.getChildAt(index);
                    bubble.bindCode(codes.get(bubble.messageId));
                }
                scheduleCodes();
            });
        });
    }

    private void setState(String message, Runnable retry) {
        state.setVisibility(showingSpam || message.isEmpty() ? GONE : VISIBLE);
        state.setText(message);
        state.setOnClickListener(retry == null ? null : view -> retry.run());
        state.setClickable(retry != null);
    }

    private boolean copy(String text) {
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return false;
        ClipData clip = ClipData.newPlainText("", text);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        return true;
    }

    private void toggleSpam() {
        showingSpam = !showingSpam;
        hideKeyboard();
        updateSpamButton();
        list.setVisibility(showingSpam ? GONE : VISIBLE);
        updateComposerVisibility();
        if (!showingSpam) {
            dismissReadNotification = true;
            scheduleReload();
            scheduleCodes();
        }
        latest.setVisibility(!showingSpam && focusId > 0 ? VISIBLE : GONE);
        older.setVisibility(!showingSpam && Boolean.TRUE.equals(older.getTag()) ? VISIBLE : GONE);
        state.setVisibility(!showingSpam && state.length() > 0 ? VISIBLE : GONE);
        spamList.setVisibility(showingSpam ? VISIBLE : GONE);
        olderSpam.setVisibility(showingSpam && beforeSpamId > 0 ? VISIBLE : GONE);
        if (showingSpam && spamRows.rows.isEmpty()) {
            spamStatus.setText(words("Loading spam…", "در حال بارگیری هرزنامه‌ها…"));
            spamStatus.setVisibility(VISIBLE);
        } else spamStatus.setVisibility(GONE);
        loadSpam(false);
    }

    private void updateSpamButton() {
        String label = showingSpam ? words("Messages", "پیام‌ها") : words("Spam", "هرزنامه");
        if (!showingSpam && unreadSpam > 0) label += "  " + (unreadSpam > 99 ? "99+" : Integer.toString(unreadSpam));
        spamButton.setText(label);
        spamButton.setContentDescription(showingSpam || unreadSpam == 0 ? label :
                words("Spam", "هرزنامه") + ", " + unreadSpam + words(" unread", " خوانده‌نشده"));
    }

    private void loadSpam(boolean append) {
        if (closed || address.isEmpty()) return;
        int token = ++spamGeneration;
        boolean include = showingSpam;
        Bundle args = request();
        args.putBoolean("include", include);
        if (append) {
            args.putLong("before", beforeSpam);
            args.putLong("id", beforeSpamId);
        }
        spamLoading = true;
        olderSpam.setEnabled(false);
        reader.execute(() -> {
            Bundle response = callServices("native_thread_spam", args);
            main.post(() -> {
                if (closed || token != spamGeneration) return;
                spamLoading = false;
                olderSpam.setEnabled(true);
                if (response == null) {
                    if (showingSpam && spamRows.rows.isEmpty()) {
                        spamStatus.setText(words("Spam unavailable. Tap to retry.", "هرزنامه در دسترس نیست. برای تلاش دوباره بزنید."));
                        spamStatus.setOnClickListener(view -> loadSpam(false));
                        spamStatus.setVisibility(VISIBLE);
                    }
                    return;
                }

                unreadSpam = response.getInt("unread");
                updateSpamButton();
                if (!include) return;
                int previous = spamList.getFirstVisiblePosition();
                View first = spamList.getChildAt(0);
                int top = first == null ? 0 : first.getTop();
                boolean follow = spamList.getLastVisiblePosition() >= spamRows.rows.size() - 1;
                ArrayList<Bundle> rows = new ArrayList<>();
                Parcelable[] records = response.getParcelableArray("rows");
                if (records != null) {
                    for (Parcelable record : records)
                        if (record instanceof Bundle) rows.add((Bundle) record);
                }
                Collections.reverse(rows);
                if (!append) spamRows.rows.clear();
                spamRows.rows.addAll(0, rows);
                spamRows.notifyDataSetChanged();
                beforeSpam = response.getLong("before");
                beforeSpamId = response.getLong("id");
                olderSpam.setVisibility(beforeSpamId > 0 ? VISIBLE : GONE);
                if (append && first != null) spamList.setSelectionFromTop(previous + rows.size(), top);
                else if (follow && !spamRows.rows.isEmpty()) spamList.setSelection(spamRows.rows.size() - 1);
                else if (first != null) spamList.setSelectionFromTop(previous, top);
                spamStatus.setText(words("No spam from this sender", "از این فرستنده هرزنامه‌ای نیست"));
                spamStatus.setOnClickListener(null);
                spamStatus.setVisibility(spamRows.rows.isEmpty() ? VISIBLE : GONE);
                spamList.post(this::markVisibleSpam);
            });
        });
    }

    private Bundle callServices(String method, Bundle arguments) {
        try {
            return activity.getContentResolver().call(SERVICES, method, null, arguments);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private void markVisibleSpam() {
        if (!showingSpam || closed || !observingSpam || spamLoading || !hasWindowFocus()) return;
        ArrayList<Long> viewed = new ArrayList<>();
        int first = Math.max(0, spamList.getFirstVisiblePosition());
        int last = Math.min(spamList.getLastVisiblePosition(), spamRows.rows.size() - 1);
        for (int index = first; index <= last && viewed.size() < 30; index++) {
            Bundle message = spamRows.rows.get(index);
            long id = message.getLong("id");
            if (message.getBoolean("unread") && spamSeen.add(id)) viewed.add(id);
        }
        if (viewed.isEmpty()) return;

        Bundle args = request();
        long[] ids = new long[viewed.size()];
        for (int index = 0; index < viewed.size(); index++) ids[index] = viewed.get(index);
        args.putLongArray("ids", ids);
        commands.execute(() -> {
            if (callServices("native_thread_spam_read", args) == null)
                main.post(() -> spamSeen.removeAll(viewed));
        });
    }

    private final class Bubble extends LinearLayout {
        final TextView day;
        final LinearLayout box;
        final TextView body;
        final TextView time;
        final Runnable resetCopy = () -> showCopyState(false);
        Button copyCode;
        String currentCode;
        long messageId;
        String formattedTime;
        int subscription;
        final GradientDrawable background = new GradientDrawable();

        Bubble() {
            super(activity);
            setOrientation(VERTICAL);
            setPaddingRelative(dp(12), dp(3), dp(12), dp(3));
            day = label("", 13, secondary);
            day.setGravity(Gravity.CENTER);
            day.setTextDirection(persian ? TEXT_DIRECTION_RTL : TEXT_DIRECTION_LTR);
            day.setTypeface(Typeface.DEFAULT_BOLD);
            day.setPadding(0, dp(9), 0, dp(7));
            addView(day, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            box = new LinearLayout(activity);
            box.setOrientation(VERTICAL);
            box.setPaddingRelative(dp(13), dp(9), dp(13), dp(7));
            background.setCornerRadius(dp(16));
            box.setBackground(background);
            addView(box, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
            body = label("", 16, foreground);
            body.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
            box.addView(body, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
            time = label("", 12, secondary);
            time.setPadding(0, dp(4), 0, 0);
            box.addView(time, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        }

        void bind(long id, long stamp, boolean separateDay, boolean outgoing, boolean spam, boolean selected,
                  String text, String formattedTime, int subscription, String code) {
            if (messageId != id && copyCode != null) {
                currentCode = null;
                copyCode.removeCallbacks(resetCopy);
                showCopyState(false);
            }
            messageId = id;
            this.formattedTime = formattedTime;
            this.subscription = subscription;
            day.setVisibility(separateDay ? VISIBLE : GONE);
            if (separateDay) day.setText(dates.date(stamp));
            int side = outgoing ? Gravity.END : Gravity.START;
            LayoutParams boxParams = (LayoutParams) box.getLayoutParams();
            boxParams.gravity = side;
            box.setLayoutParams(boxParams);
            int maxWidth = (int) (getResources().getDisplayMetrics().widthPixels * .78f) - dp(26);
            body.setMaxWidth(Math.max(dp(100), maxWidth));
            body.setText(text);
            int color = spam ? (dark ? 0xff3a2b27 : 0xffffede5)
                    : outgoing ? (dark ? 0xff27423d : 0xffd9eee7) : (dark ? 0xff292b30 : 0xfff1f3f5);
            background.setColor(color);
            background.setStroke(selected || spam ? dp(1) : 0, spam ? (dark ? 0xffba886b : 0xffa65331) : accent);
            refreshSim();
            bindCode(code);
            box.setOnLongClickListener(anchor -> {
                PopupMenu menu = new PopupMenu(activity, anchor);
                menu.getMenu().add(words("Copy message", "کپی پیام")).setOnMenuItemClickListener(item -> {
                    if (copy(text)) android.widget.Toast.makeText(activity, words("Copied", "کپی شد"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                });
                menu.show();
                return true;
            });
        }

        void bindCode(String code) {
            boolean available = code != null && !code.isEmpty();
            if (copyCode == null) {
                if (!available) return;
                createCopyButton();
            }
            if (!android.text.TextUtils.equals(currentCode, code)) {
                copyCode.removeCallbacks(resetCopy);
                showCopyState(false);
            }
            currentCode = code;
            copyCode.setVisibility(available ? VISIBLE : GONE);
        }

        private void createCopyButton() {
            copyCode = button("");
            copyCode.setTextSize(13);
            copyCode.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            copyCode.setMinWidth(dp(108));
            copyCode.setMinimumWidth(dp(108));
            copyCode.setMinHeight(dp(48));
            copyCode.setMinimumHeight(dp(48));
            copyCode.setPaddingRelative(dp(12), dp(9), dp(12), dp(9));
            copyCode.setGravity(Gravity.CENTER);
            copyCode.setCompoundDrawablePadding(dp(7));
            copyCode.setCompoundDrawableTintList(ColorStateList.valueOf(accent));
            copyCode.setBackground(new InsetDrawable(touchSurface(dark ? 0xff203e38 : 0xffe2f2ed, 18,
                    dark ? 0xff416d62 : 0xffafcfc5), 0, dp(6), 0, dp(6)));
            copyCode.setOnClickListener(view -> {
                if (currentCode == null || currentCode.isEmpty() || !copy(currentCode)) return;
                showCopyState(true);
                copyCode.announceForAccessibility(copyCode.getText());
                copyCode.removeCallbacks(resetCopy);
                copyCode.postDelayed(resetCopy, 1600);
            });
            box.addView(copyCode, 1, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        }

        private void showCopyState(boolean copied) {
            copyCode.setText(copied ? words("Copied", "کپی شد") : words("Copy code", "کپی کد"));
            String icon = copied ? "ic_inbox_check" : "ic_inbox_copy";
            int drawable = getResources().getIdentifier(icon, "drawable", activity.getPackageName());
            copyCode.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, 0, 0, 0);
        }

        void refreshSim() {
            int slot = simSlot(subscription);
            time.setText(slot > 0 ? formattedTime + " · " + simLabel(slot) : formattedTime);
        }
    }

    private final class SpamRows extends BaseAdapter {
        final ArrayList<Bundle> rows = new ArrayList<>();
        @Override public int getCount() { return rows.size(); }
        @Override public Bundle getItem(int index) { return rows.get(index); }
        @Override public long getItemId(int index) { return getItem(index).getLong("id"); }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int index, View view, ViewGroup parent) {
            Bubble bubble = view == null ? new Bubble() : (Bubble) view;
            Bundle message = getItem(index);
            long date = message.getLong("time");
            boolean newDay = index == 0 || dates.dayKey(getItem(index - 1).getLong("time")) != dates.dayKey(date);
            bubble.bind(message.getLong("id"), date, newDay, false, true, false, message.getString("body", ""),
                    words("Spam", "هرزنامه") + " · " + dates.time(date),
                    message.getInt("subscription", -1), message.getString("code"));
            return bubble;
        }
    }

    private final class Rows extends BaseAdapter {
        final List<SmsRows> rows = new ArrayList<>();
        @Override public int getCount() { return rows.size(); }
        @Override public SmsRows getItem(int index) { return rows.get(index); }
        @Override public long getItemId(int index) { return getItem(index).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int index, View view, ViewGroup parent) {
            Bubble bubble = view == null ? new Bubble() : (Bubble) view;
            SmsRows sms = getItem(index);
            boolean outgoing = sms.type != 1;
            String time = dates.time(sms.date);
            if (outgoing) {
                if (sms.type == 5 || sms.status >= 64) time += " · " + words("Failed", "ناموفق");
                else if (sms.type == 2) time += " · " + (sms.status == 0 ? words("Delivered", "تحویل شد") : words("Sent", "ارسال شد"));
                else if (sms.type == 4 && System.currentTimeMillis() - sms.date > 600000)
                    time += " · " + words("Unconfirmed", "تأیید نشده");
                else time += " · " + words("Pending", "در انتظار");
            }
            boolean newDay = index == 0 || dates.dayKey(getItem(index - 1).date) != dates.dayKey(sms.date);
            bubble.bind(sms.id, sms.date, newDay, outgoing, false, sms.id == focusId, sms.body,
                    time, sms.subscription, outgoing ? null : codes.get(sms.id));
            return bubble;
        }
    }
}
