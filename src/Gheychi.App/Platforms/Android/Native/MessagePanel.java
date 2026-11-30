package com.neuralstring.gheychilite;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

abstract class MessagePanel extends LinearLayout {
    final Activity activity;
    final boolean persian;
    final boolean dark;
    final int foreground;
    final int secondary;
    final int accent;

    MessagePanel(Activity activity, boolean dark, boolean persian, int foreground, int secondary, int accent) {
        super(activity);
        this.activity = activity;
        this.dark = dark;
        this.persian = persian;
        this.foreground = foreground;
        this.secondary = secondary;
        this.accent = accent;
        setOrientation(VERTICAL);
        setBackgroundColor(dark ? 0xff121212 : 0xfff1f3f4);
        setLayoutDirection(persian ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        setFocusableInTouchMode(true);
    }

    LinearLayout header(Runnable close) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(backButton(activity, persian, accent, close), new LayoutParams(dp(48), dp(48)));
        addView(header, new LayoutParams(MATCH_PARENT, dp(54)));
        return header;
    }

    static void applyIcon(ImageView target, String name, int tint) {
        Context context = target.getContext();
        target.setImageResource(context.getResources().getIdentifier(name, "drawable", context.getPackageName()));
        target.setColorFilter(tint);
    }

    static ImageButton backButton(Activity activity, boolean persian, int accent, Runnable close) {
        ImageButton back = new ImageButton(activity, null, android.R.attr.borderlessButtonStyle);
        applyIcon(back, "ic_inbox_back", accent);
        back.setScaleType(ImageView.ScaleType.CENTER);
        if (persian) back.setScaleX(-1);
        back.setContentDescription(persian ? "بازگشت" : "Back");
        back.setOnClickListener(view -> close.run());
        return back;
    }

    TextView heading(String title) {
        TextView heading = label(title, 20, foreground);
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        return heading;
    }

    Button button(String value) {
        Button button = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(value);
        button.setTextColor(accent);
        return button;
    }

    EditText editor(String hint) {
        EditText editor = new EditText(activity);
        editor.setTextSize(16);
        editor.setTextColor(foreground);
        editor.setHintTextColor(secondary);
        editor.setHint(hint);
        editor.setBackgroundTintList(ColorStateList.valueOf(accent));
        return editor;
    }

    GradientDrawable surface(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    RippleDrawable touchSurface(int fill, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x29ffffff : 0x18000000),
                surface(fill, radius, stroke), surface(0xffffffff, radius, 0));
    }

    TextView label(String value, int size, int color) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        return text;
    }

    void hideKeyboard() {
        InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(getWindowToken(), 0);
        requestFocus();
    }

    void showKeyboard(View editor) {
        editor.requestFocus();
        editor.post(() -> {
            if (!editor.isFocused() || !editor.hasWindowFocus()) return;
            InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    String words(String english, String farsi) { return persian ? farsi : english; }
    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
