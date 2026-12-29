package app.shipiao.autobk;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared receipt for the accessibility overlay and the pending-record dialog. */
public final class ConfirmUiBuilder {
    public interface Listener {
        void onConfirm(ParsedRecord edited, Runnable onFailure);
        void onIgnore(ParsedRecord record);
        void onDefer(ParsedRecord record);
    }

    private static final int INK = 0xff211f22, MUTED = 0xff69656a, PAPER = 0xfffffdfb,
            FIELD = 0xfff2efed, ACCENT = 0xffaa4327, GREEN = 0xff087152, BLUE = 0xff315a99;
    private final Context ctx;
    private final ParsedRecord record;
    private final Listener listener;
    private final List<LedgerBridge.LedgerMeta> ledgers;
    private final boolean pickLedger;
    private final LinearLayout card, editor, selectors;
    private final ScrollView scroll;
    private final EditText amount, title, note;
    private final TextView sign, summary, error;
    private final Button edit, ignore, later, confirm;
    private String ledgerId, accountId, type, category;
    private List<LedgerCodec.AccountOption> accounts;
    private Map<String, Object> document;
    private boolean submitted;

    public static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    public static View buildCard(Context ctx, ParsedRecord record, Listener listener) {
        return new ConfirmUiBuilder(ctx, record, listener, false).card;
    }

    static View imageEditor(Context ctx, ParsedRecord record, Listener listener) {
        ConfirmUiBuilder ui = new ConfirmUiBuilder(ctx,record,listener,true);
        ui.confirm.setText("保存修改");
        ui.ignore.setText("取消");
        ui.later.setVisibility(View.GONE);
        ui.expand(true);
        return ui.card;
    }

    private ConfirmUiBuilder(Context ctx, ParsedRecord record, Listener listener, boolean batchEdit) {
        this.ctx = ctx;
        this.record = record;
        this.listener = listener;
        AutobkConfig cfg = new AutobkConfig(ctx);
        ledgers = LedgerBridge.listWritableLedgers(ctx);
        String target = record.ledgerId.isEmpty() ? cfg.getDefaultLedgerId() : record.ledgerId;
        boolean missing = !target.equals(LedgerBridge.resolveWritableLedgerId(ctx, target));
        pickLedger = !batchEdit && (missing || cfg.isPickLedgerOnConfirmEnabled());
        type = record.type;
        category = record.category;
        loadLedger(missing ? "" : target);

        card = column();
        card.setBackground(background(PAPER, 24));
        card.setElevation(px(8));
        card.setPadding(px(16), px(6), px(16), px(16));
        card.setFocusableInTouchMode(true);
        card.setClickable(true);
        LinearLayout header = row();
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(app.shipiao.R.drawable.ticket);
        header.addView(icon, new LinearLayout.LayoutParams(px(30), px(30)));
        LinearLayout source = column();
        source.setPadding(px(9), 0, 0, 0);
        source.addView(label("拾票记账", 14, INK, true));
        String time = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.CHINA)
                .format(new java.util.Date(record.timestampMs > 0 ? record.timestampMs : System.currentTimeMillis()));
        source.addView(label(record.sourceName + " · " + ParsedRecord.channelLabel(record.channel)
                + " · " + time, 12, MUTED, false));
        header.addView(source, weight(1));
        edit = button("编辑", 0x00000000, ACCENT);
        edit.setOnClickListener(v -> expand(editorHidden()));
        header.addView(edit);
        card.addView(header, full(2));

        scroll = new ScrollView(ctx);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = column();
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1));

        LinearLayout value = row();
        sign = label("", 23, INK, true);
        value.addView(sign);
        amount = input("金额", record.amountYuanString());
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setTextSize(32);
        amount.setTypeface(Typeface.DEFAULT_BOLD);
        amount.setSelectAllOnFocus(true);
        amount.setPadding(px(4), 0, 0, 0);
        amount.setBackground(null);
        value.addView(amount, weight(1));
        body.addView(value, full(4));

        summary = label("", 15, INK, true);
        summary.setOnClickListener(v -> expand(true));
        summary.setMinHeight(px(48));
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setBackground(touch(0x00000000, 10));
        body.addView(summary, full(0));
        editor = column();
        title = input("标题", record.title);
        note = input("添加备注（选填）", record.note.equals(record.title) ? "" : record.note);
        editor.addView(field("标题", title), full(4));
        selectors = column();
        editor.addView(selectors, full(4));
        editor.addView(field("备注", note), full(4));
        body.addView(editor, full(0));

        TextView warning = label("疑似重复 · 近期有同金额记录，请核对后再入账", 13, 0xff8a410e, true);
        warning.setBackground(background(0xffffefd8, 12));
        warning.setPadding(px(12), px(10), px(12), px(10));
        warning.setVisibility(record.possibleDuplicate ? View.VISIBLE : View.GONE);
        card.addView(warning, full(6));
        error = label("", 13, ACCENT, true);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        card.addView(error, full(6));

        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setColor(0xffd7d0ca);
        dash.setStrokeWidth(px(1));
        dash.setPathEffect(new DashPathEffect(new float[]{px(4), px(4)}, 0));
        card.addView(new View(ctx) {
            @Override protected void onDraw(Canvas c) {
                c.drawLine(0, getHeight()/2f, getWidth(), getHeight()/2f, dash);
            }
        }, new LinearLayout.LayoutParams(MATCH_PARENT, px(22)));

        LinearLayout actions = row();
        ignore = button("忽略", FIELD, MUTED);
        later = button("稍后", FIELD, INK);
        confirm = button(record.possibleDuplicate ? "仍要入账" : "确认入账",
                record.possibleDuplicate ? ACCENT : INK, 0xffffffff);
        ignore.setOnClickListener(v -> { if (lock()) listener.onIgnore(record); });
        later.setOnClickListener(v -> { if (lock()) listener.onDefer(record); });
        confirm.setOnClickListener(v -> submit());
        for (Button b : new Button[]{ignore, later, confirm}) {
            LinearLayout.LayoutParams lp = weight(b == confirm ? 1.8f : 1);
            if (b != confirm) lp.rightMargin = px(8);
            actions.addView(b, lp);
        }
        card.addView(actions, full(0));
        // Only build the category / ledger / account buttons when the editor is visible.
        boolean editing = batchEdit || missing || needsAccount();
        render(editing);
        expand(editing);
    }

    private void loadLedger(String id) {
        boolean original = ledgerId == null || id.equals(record.ledgerId);
        ledgerId = id;
        document = Collections.emptyMap();
        if (!id.isEmpty()) {
            try {
                synchronized (LedgerBridge.LOCK) {
                    document = MiniJson.parseObject(LedgerCodec.readUtf8(LedgerBridge.file(ctx, id)));
                }
            } catch (Exception ignored) { /* The writer revalidates the document before posting. */ }
        }
        accounts = LedgerCodec.accountsFromDocument(document);
        accountId = resolveInitialAccountId(original ? record : record.withAccountId(""), accounts);
    }

    private boolean needsAccount() { return !accounts.isEmpty() && accountId.isEmpty(); }
    private boolean editorHidden() { return editor.getVisibility() != View.VISIBLE; }

    private void expand(boolean open) {
        if (open && selectors.getChildCount() == 0) render();
        editor.setVisibility(open ? View.VISIBLE : View.GONE);
        summary.setVisibility(open ? View.GONE : View.VISIBLE);
        edit.setText(open ? "收起" : "编辑");
        edit.setStateDescription(open ? "已展开" : "已收起");
        if (!open) {
            card.requestFocus();
            if (card.isAttachedToWindow()) ctx.getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(card.getWindowToken(), 0);
            renderSummary();
        }
        scroll.scrollTo(0, 0);
    }

    private Map<String, String> categories() { return LedgerCodec.categoryOptions(document, type); }

    private void renderSummary() {
        String ledger = "", account = accounts.isEmpty() ? record.sourceName : "待选账户";
        for (LedgerBridge.LedgerMeta l : ledgers) if (l.id.equals(ledgerId)) ledger = l.name;
        for (LedgerCodec.AccountOption a : accounts) if (a.id.equals(accountId)) account = a.name;
        String name = title.getText().toString().trim();
        String first = (name.isEmpty() ? record.sourceName : name) + "  ·  " + ParsedRecord.typeLabel(type)
                + "  ·  " + categories().get(category);
        android.text.SpannableString info = new android.text.SpannableString(first + "\n"
                + (ledger.isEmpty() ? "待选账本" : ledger) + "  /  " + account);
        info.setSpan(new android.text.style.ForegroundColorSpan(MUTED), first.length(), info.length(), 0);
        info.setSpan(new android.text.style.RelativeSizeSpan(.88f), first.length(), info.length(), 0);
        summary.setText(info);
        summary.setLineSpacing(px(3), 1);
    }

    private void render() {
        render(true);
    }

    private void render(boolean buildSelectors) {
        boolean income = ParsedRecord.TYPE_INCOME.equals(type), transfer = ParsedRecord.TYPE_TRANSFER.equals(type);
        sign.setText((income ? "+" : transfer ? "" : "−") + ("CNY".equals(record.currency) ? "¥" : record.currency));
        int tone = income ? GREEN : transfer ? BLUE : ACCENT;
        amount.setTextColor(tone);
        sign.setTextColor(tone);
        Map<String, String> choices = categories();
        if (!choices.containsKey(category)) category = choices.keySet().iterator().next();
        if (!buildSelectors) return;
        selectors.removeAllViews();
        LinearLayout types = row();
        for (String t : new String[]{ParsedRecord.TYPE_EXPENSE, ParsedRecord.TYPE_INCOME, ParsedRecord.TYPE_TRANSFER}) {
            Button option = choice(ParsedRecord.typeLabel(t), type.equals(t), tone);
            option.setOnClickListener(v -> {
                if (type.equals(t)) return;
                type = t;
                if (record.type.equals(t)) category = record.category;
                render();
            });
            types.addView(option, weight(1));
        }
        selectors.addView(types, full(0));
        LinearLayout cats = options("分类");
        for (Map.Entry<String, String> entry : choices.entrySet()) {
            Button option = choice(entry.getValue(), entry.getKey().equals(category), INK);
            option.setOnClickListener(v -> { category = entry.getKey(); render(); });
            cats.addView(option);
        }
        if (pickLedger) {
            LinearLayout books = options("账本");
            for (LedgerBridge.LedgerMeta l : ledgers) {
                Button option = choice(l.name, ledgerId.equals(l.id), INK);
                option.setOnClickListener(v -> {
                    if (!ledgerId.equals(l.id)) { loadLedger(l.id); render(); }
                });
                books.addView(option);
            }
        }
        if (!accounts.isEmpty()) {
            LinearLayout row = options("账户");
            for (LedgerCodec.AccountOption a : accounts) {
                Button option = choice(a.name, accountId.equals(a.id), INK);
                option.setOnClickListener(v -> { accountId = a.id; render(); });
                row.addView(option);
            }
        }
        showError(ledgerId.isEmpty() ? "原账本不可用，请重新选择账本" : needsAccount() ? "请选择入账账户" : "");
    }

    private void submit() {
        if (submitted) return;
        if (ledgerId.isEmpty() || needsAccount()) { expand(true); render(); return; }
        long fen = RuleEngine.parseYuanToFen(amount.getText().toString().trim());
        if (fen <= 0) {
            showError("请输入大于 0 的金额，最多保留两位小数");
            amount.requestFocus();
            return;
        }
        if (!lock()) return;
        ParsedRecord edited = record.withEdits(type, fen, category, title.getText().toString().trim(),
                note.getText().toString().trim(), ParsedRecord.STATUS_PENDING)
                .withAccountId(accountId).withLedgerId(ledgerId);
        listener.onConfirm(edited, () -> setSubmitted(false));
    }

    private void showError(String message) {
        error.setText(message);
        error.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private boolean lock() {
        if (submitted) return false;
        setSubmitted(true);
        return true;
    }

    private void setSubmitted(boolean value) {
        submitted = value;
        for (Button b : new Button[]{confirm, later, ignore}) {
            b.setEnabled(!value);
            b.setAlpha(value ? .55f : 1);
        }
    }

    private int px(int value) { return dp(ctx, value); }

    private LinearLayout.LayoutParams full(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = px(top);
        return lp;
    }

    private LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, WRAP_CONTENT, w);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(px(radius));
        return drawable;
    }

    private RippleDrawable touch(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(fill == INK || fill == ACCENT ? 0x40ffffff : 0x22000000),
                background(fill, radius), background(0xffffffff, radius));
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView v = new TextView(ctx);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private EditText input(String hint, String text) {
        EditText field = new EditText(ctx);
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setText(text);
        field.setTextSize(15);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setSingleLine(true);
        field.setMinHeight(px(48));
        field.setPadding(px(10), 0, px(10), 0);
        field.setBackground(background(FIELD, 12));
        return field;
    }

    private LinearLayout field(String name, View control) {
        LinearLayout line = row();
        TextView caption = label(name, 13, MUTED, false);
        caption.setMinWidth(px(46));
        line.addView(caption);
        line.addView(control, weight(1));
        return line;
    }

    private LinearLayout options(String name) {
        HorizontalScrollView viewport = new HorizontalScrollView(ctx);
        LinearLayout options = row();
        viewport.addView(options);
        viewport.setHorizontalScrollBarEnabled(false);
        viewport.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            // Align a complete chip at the left edge even when the selection is near the end.
            int width = v.getWidth(), count = options.getChildCount();
            if (count == 0 || width == 0) return;
            int end = options.getChildAt(count - 1).getRight();
            int first = count - 1;
            while (first > 0 && end - options.getChildAt(first - 1).getLeft() <= width) first--;
            int gutter = Math.max(0, width - (end - options.getChildAt(first).getLeft()));
            options.setPadding(0, 0, gutter, 0);
            for (int i = 0; i < count; i++) {
                View item = options.getChildAt(i);
                if (item.isSelected()) {
                    int start = i > 0 && item.getRight() - options.getChildAt(i - 1).getLeft() <= width ? i - 1 : i;
                    int x = options.getChildAt(Math.min(first, start)).getLeft();
                    viewport.post(() -> viewport.scrollTo(x, 0));
                    break;
                }
            }
        });
        selectors.addView(field(name, viewport), full(0));
        return options;
    }

    private Button button(String text, int fill, int color) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(color);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setBackground(touch(fill, 15));
        b.setMinimumWidth(px(48));
        b.setMinWidth(px(48));
        b.setMinHeight(px(48));
        b.setPadding(px(6), px(4), px(6), px(4));
        return b;
    }

    private Button choice(String text, boolean active, int tone) {
        Button b = button(text, active ? tone : 0x00000000, active ? 0xffffffff : MUTED);
        b.setBackground(new android.graphics.drawable.InsetDrawable(b.getBackground(), px(2), px(5), px(2), px(5)));
        b.setSelected(active);
        b.setPadding(px(12), px(4), px(12), px(4));
        b.setTextSize(13);
        b.setMinimumWidth(px(56));
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return b;
    }

    static String resolveInitialAccountId(ParsedRecord record, List<LedgerCodec.AccountOption> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return record.accountId == null ? "" : record.accountId;
        }
        if (record.accountId != null && !record.accountId.isEmpty()) {
            for (LedgerCodec.AccountOption opt : accounts) {
                if (record.accountId.equals(opt.id)) return opt.id;
            }
        }
        String wantIcon = ParsedRecord.PKG_WECHAT.equals(record.sourcePkg) ? "wechat"
                : (ParsedRecord.PKG_ALIPAY.equals(record.sourcePkg) ? "alipay" : "");
        String wantName = ParsedRecord.PKG_WECHAT.equals(record.sourcePkg) ? "微信"
                : (ParsedRecord.PKG_ALIPAY.equals(record.sourcePkg) ? "支付宝" : "");
        for (LedgerCodec.AccountOption opt : accounts) {
            String icon = opt.icon == null ? "" : opt.icon.toLowerCase(Locale.ROOT);
            String name = opt.name == null ? "" : opt.name;
            if (!wantIcon.isEmpty() && wantIcon.equals(icon)) return opt.id;
            if (!wantName.isEmpty() && name.contains(wantName)) return opt.id;
        }
        return "";
    }
}
