package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * Builds the confirmation popup card UI shared between ConfirmOverlayManager and ConfirmDialogActivity.
 * Pure programmatic Android Views (zero R.* dependency, works cleanly inside repackaged Flutter APK).
 */
public final class ConfirmUiBuilder {
    public interface Listener {
        void onConfirm(ParsedRecord edited, Runnable onFailure);
        void onIgnore(ParsedRecord record);
        void onDefer(ParsedRecord record);
    }

    private ConfirmUiBuilder() {}

    public static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable roundBg(int color, int radiusDp, Context ctx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(ctx, radiusDp));
        return gd;
    }

    public static GradientDrawable roundStrokeBg(int fillColor, int strokeColor, int strokeDp, int radiusDp, Context ctx) {
        GradientDrawable gd = roundBg(fillColor, radiusDp, ctx);
        gd.setStroke(dp(ctx, strokeDp), strokeColor);
        return gd;
    }

    public static View buildCard(final Context ctx, final ParsedRecord record, final Listener listener) {
        final AutobkConfig cfg = new AutobkConfig(ctx);
        final List<LedgerBridge.LedgerMeta> writableLedgers = LedgerBridge.listWritableLedgers(ctx);
        String originalId = record.ledgerId.isEmpty() ? cfg.getDefaultLedgerId() : record.ledgerId;
        boolean missing = !originalId.equals(LedgerBridge.resolveWritableLedgerId(ctx, originalId));
        final boolean showLedgerPicker = missing || (cfg.isPickLedgerOnConfirmEnabled() && !writableLedgers.isEmpty());
        final String[] currentLedgerId = {missing ? "" : originalId};
        final String[] currentType = {record.type};
        final String[] currentCategory = {record.category};
        final List<LedgerCodec.AccountOption> accounts = new java.util.ArrayList<LedgerCodec.AccountOption>(
                missing ? java.util.Collections.emptyList() : LedgerBridge.listAccounts(ctx, currentLedgerId[0]));
        final String[] currentAccountId = {resolveInitialAccountId(record, accounts)};

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 18), dp(ctx, 16), dp(ctx, 18), dp(ctx, 16));
        card.setBackground(roundStrokeBg(Color.parseColor("#FFFBF5"), Color.parseColor("#E6DDD1"), 1, 20, ctx));
        card.setElevation(dp(ctx, 12));

        // Header row
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(ctx);
        String timeStr = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US)
                .format(new java.util.Date(record.timestampMs > 0 ? record.timestampMs : System.currentTimeMillis()));
        badge.setText(record.sourceName + " · " + ParsedRecord.channelLabel(record.channel) + " · " + timeStr);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTextColor(Color.parseColor("#6E5A4F"));
        badge.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        badge.setBackground(roundBg(Color.parseColor("#F1E7DA"), 12, ctx));
        header.addView(badge);

        View spacer = new View(ctx);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView conf = new TextView(ctx);
        conf.setText(missing ? "请重选账本" : "待核对");
        conf.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        conf.setTextColor(Color.parseColor("#8A7A6F"));
        header.addView(conf);
        card.addView(header);

        // Title
        TextView heading = new TextView(ctx);
        heading.setText(record.possibleDuplicate ? "疑似重复交易，仍要入账？" : "检测到一笔交易，确认记账？");
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(Color.parseColor("#2B211B"));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(ctx, 10);
        card.addView(heading, hp);

        if (record.possibleDuplicate) {
            TextView dupWarn = new TextView(ctx);
            dupWarn.setText("近期已有同金额记录。如果是连发红包或连续两笔消费，请点「仍要入账」；否则点「忽略」。");
            dupWarn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            dupWarn.setTextColor(Color.parseColor("#9A4A1C"));
            dupWarn.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));
            dupWarn.setBackground(roundStrokeBg(Color.parseColor("#FDEFE3"), Color.parseColor("#F0C5A2"), 1, 10, ctx));
            LinearLayout.LayoutParams dwp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dwp.topMargin = dp(ctx, 8);
            card.addView(dupWarn, dwp);
        }

        // Type selector row
        final LinearLayout typeRow = new LinearLayout(ctx);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        trp.topMargin = dp(ctx, 10);
        card.addView(typeRow, trp);

        // Category pills container
        HorizontalScrollView catScroll = new HorizontalScrollView(ctx);
        catScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout catRow = new LinearLayout(ctx);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catScroll.addView(catRow);
        LinearLayout.LayoutParams csp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        csp.topMargin = dp(ctx, 10);
        card.addView(catScroll, csp);

        // Ledger selector row (when enabled in auto-bookkeeping settings)
        final LinearLayout ledgerRow = new LinearLayout(ctx);
        ledgerRow.setOrientation(LinearLayout.HORIZONTAL);
        if (showLedgerPicker) {
            HorizontalScrollView ledgerScroll = new HorizontalScrollView(ctx);
            ledgerScroll.setHorizontalScrollBarEnabled(false);
            ledgerScroll.addView(ledgerRow);
            LinearLayout.LayoutParams lsp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lsp.topMargin = dp(ctx, 8);
            card.addView(ledgerScroll, lsp);
        }

        // Account selector row (loaded from selected ledger methods)
        final LinearLayout acctRow = new LinearLayout(ctx);
        acctRow.setOrientation(LinearLayout.HORIZONTAL);
        final HorizontalScrollView acctScroll = new HorizontalScrollView(ctx);
        acctScroll.setHorizontalScrollBarEnabled(false);
        acctScroll.addView(acctRow);
        LinearLayout.LayoutParams asp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        asp.topMargin = dp(ctx, 8);
        card.addView(acctScroll, asp);
        acctScroll.setVisibility(accounts.isEmpty() ? View.GONE : View.VISIBLE);

        final Runnable[] renderSelectors = new Runnable[1];
        renderSelectors[0] = new Runnable() {
            @Override
            public void run() {
                typeRow.removeAllViews();
                String[] types = {ParsedRecord.TYPE_EXPENSE, ParsedRecord.TYPE_INCOME, ParsedRecord.TYPE_TRANSFER};
                for (final String t : types) {
                    boolean active = t.equals(currentType[0]);
                    TextView pill = new TextView(ctx);
                    pill.setText(ParsedRecord.typeLabel(t));
                    pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    pill.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    pill.setGravity(Gravity.CENTER);
                    pill.setPadding(dp(ctx, 12), dp(ctx, 7), dp(ctx, 12), dp(ctx, 7));
                    pill.setTextColor(active ? Color.WHITE : Color.parseColor("#5B4C42"));
                    pill.setBackground(roundBg(
                            active ? Color.parseColor(ParsedRecord.TYPE_INCOME.equals(t) ? "#2B8A5B"
                                    : (ParsedRecord.TYPE_TRANSFER.equals(t) ? "#4A66A0" : "#C45B38"))
                                    : Color.parseColor("#F0E9DF"),
                            14, ctx));
                    pill.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            currentType[0] = t;
                            renderSelectors[0].run();
                        }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    lp.rightMargin = dp(ctx, 6);
                    typeRow.addView(pill, lp);
                }

                catRow.removeAllViews();
                java.util.Map<String, Object> doc = java.util.Collections.emptyMap();
                if (!currentLedgerId[0].isEmpty()) {
                    try {
                        doc = MiniJson.parseObject(LedgerCodec.readUtf8(LedgerBridge.file(ctx, currentLedgerId[0])));
                    } catch (Exception ignored) { /* Commit revalidates the current document. */ }
                }
                java.util.Map<String, String> choices = LedgerCodec.categoryOptions(doc, currentType[0]);
                if (!choices.containsKey(currentCategory[0])) currentCategory[0] = choices.keySet().iterator().next();
                for (final String c : choices.keySet()) {
                    boolean active = c.equals(currentCategory[0]);
                    TextView chip = new TextView(ctx);
                    chip.setText(choices.get(c));
                    chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    chip.setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6));
                    chip.setTextColor(active ? Color.WHITE : Color.parseColor("#5B4C42"));
                    chip.setBackground(roundBg(
                            active ? Color.parseColor("#2B211B") : Color.parseColor("#EFE7DC"),
                            12, ctx));
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            currentCategory[0] = c;
                            renderSelectors[0].run();
                        }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(ctx, 6);
                    catRow.addView(chip, lp);
                }

                if (showLedgerPicker) {
                    ledgerRow.removeAllViews();
                    TextView lblL = new TextView(ctx);
                    lblL.setText("账本:");
                    lblL.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    lblL.setTextColor(Color.parseColor("#8A7A6F"));
                    lblL.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams lpLblL = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lpLblL.rightMargin = dp(ctx, 6);
                    lpLblL.gravity = Gravity.CENTER_VERTICAL;
                    ledgerRow.addView(lblL, lpLblL);

                    for (final LedgerBridge.LedgerMeta lm : writableLedgers) {
                        boolean active = lm.id.equals(currentLedgerId[0]);
                        TextView lChip = new TextView(ctx);
                        lChip.setText(lm.name);
                        lChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        lChip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        lChip.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
                        lChip.setTextColor(active ? Color.WHITE : Color.parseColor("#5B4C42"));
                        lChip.setBackground(roundBg(
                                active ? Color.parseColor("#1D7A5F") : Color.parseColor("#EFE7DC"),
                                11, ctx));
                        lChip.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (!lm.id.equals(currentLedgerId[0])) {
                                    currentLedgerId[0] = lm.id;
                                    accounts.clear();
                                    accounts.addAll(LedgerBridge.listAccounts(ctx, currentLedgerId[0]));
                                    currentAccountId[0] = resolveInitialAccountId(record.withAccountId(""), accounts);
                                    renderSelectors[0].run();
                                }
                            }
                        });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        lp.rightMargin = dp(ctx, 6);
                        ledgerRow.addView(lChip, lp);
                    }
                }

                acctScroll.setVisibility(accounts.isEmpty() ? View.GONE : View.VISIBLE);
                if (!accounts.isEmpty()) {
                    acctRow.removeAllViews();
                    TextView lbl = new TextView(ctx);
                    lbl.setText("账户:");
                    lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    lbl.setTextColor(Color.parseColor("#8A7A6F"));
                    lbl.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams lpLbl = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lpLbl.rightMargin = dp(ctx, 6);
                    lpLbl.gravity = Gravity.CENTER_VERTICAL;
                    acctRow.addView(lbl, lpLbl);

                    for (final LedgerCodec.AccountOption opt : accounts) {
                        boolean active = opt.id.equals(currentAccountId[0]);
                        TextView aChip = new TextView(ctx);
                        aChip.setText(opt.name);
                        aChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        aChip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        aChip.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
                        aChip.setTextColor(active ? Color.WHITE : Color.parseColor("#5B4C42"));
                        aChip.setBackground(roundBg(
                                active ? Color.parseColor("#4A66A0") : Color.parseColor("#EFE7DC"),
                                11, ctx));
                        aChip.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                currentAccountId[0] = opt.id;
                                renderSelectors[0].run();
                            }
                        });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        lp.rightMargin = dp(ctx, 6);
                        acctRow.addView(aChip, lp);
                    }
                }
            }
        };
        renderSelectors[0].run();

        // Amount input
        LinearLayout amtRow = new LinearLayout(ctx);
        amtRow.setOrientation(LinearLayout.HORIZONTAL);
        amtRow.setGravity(Gravity.CENTER_VERTICAL);
        amtRow.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
        amtRow.setBackground(roundBg(Color.parseColor("#F6EFE6"), 14, ctx));
        LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        arp.topMargin = dp(ctx, 12);

        TextView yen = new TextView(ctx);
        yen.setText("¥");
        yen.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        yen.setTypeface(Typeface.DEFAULT_BOLD);
        yen.setTextColor(Color.parseColor("#2B211B"));
        amtRow.addView(yen);

        final EditText amtInput = new EditText(ctx);
        amtInput.setBackground(null);
        amtInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amtInput.setText(record.amountYuanString());
        amtInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        amtInput.setTypeface(Typeface.DEFAULT_BOLD);
        amtInput.setTextColor(Color.parseColor("#2B211B"));
        amtInput.setPadding(dp(ctx, 8), 0, 0, 0);
        amtRow.addView(amtInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(amtRow, arp);

        // Title / merchant input
        final EditText titleInput = styledInput(ctx, "商户 / 标题", record.title);
        LinearLayout.LayoutParams tip = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tip.topMargin = dp(ctx, 8);
        card.addView(titleInput, tip);

        // Note input
        final EditText noteInput = styledInput(ctx, "备注（可选）", record.note);
        LinearLayout.LayoutParams nip = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nip.topMargin = dp(ctx, 8);
        card.addView(noteInput, nip);

        // Action buttons row
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brp.topMargin = dp(ctx, 14);

        final boolean[] submitted = {false};
        final Button ignoreBtn = makeBtn(ctx, "忽略", "#EFE7DC", "#6E5A4F");
        final Button laterBtn = makeBtn(ctx, "稍后", "#EFE7DC", "#4A403A");
        final Button confirmBtn = makeBtn(ctx, record.possibleDuplicate ? "仍要入账" : "确认入账",
                record.possibleDuplicate ? "#C45B38" : "#2B211B", "#FFFFFF");

        final Runnable restoreButtons = new Runnable() {
            @Override
            public void run() {
                submitted[0] = false;
                ignoreBtn.setEnabled(true);
                laterBtn.setEnabled(true);
                confirmBtn.setEnabled(true);
            }
        };
        final Runnable lockButtons = new Runnable() {
            @Override
            public void run() {
                submitted[0] = true;
                ignoreBtn.setEnabled(false);
                laterBtn.setEnabled(false);
                confirmBtn.setEnabled(false);
            }
        };

        ignoreBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (submitted[0]) return;
                lockButtons.run();
                listener.onIgnore(record);
            }
        });
        LinearLayout.LayoutParams ibp = new LinearLayout.LayoutParams(0, dp(ctx, 44), 1f);
        ibp.rightMargin = dp(ctx, 8);
        btnRow.addView(ignoreBtn, ibp);

        laterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (submitted[0]) return;
                lockButtons.run();
                listener.onDefer(record);
            }
        });
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(0, dp(ctx, 44), 1f);
        lbp.rightMargin = dp(ctx, 8);
        btnRow.addView(laterBtn, lbp);

        confirmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (submitted[0]) return;
                if (currentLedgerId[0].isEmpty() || (!accounts.isEmpty() && currentAccountId[0].isEmpty())) {
                    Toast.makeText(ctx, "请选择有效账本和付款账户", Toast.LENGTH_SHORT).show();
                    return;
                }
                long fen = RuleEngine.parseYuanToFen(amtInput.getText().toString().trim());
                if (fen <= 0) {
                    Toast.makeText(ctx, "请输入大于 0 的金额", Toast.LENGTH_SHORT).show();
                    return;
                }
                lockButtons.run();
                ParsedRecord edited = record.withEdits(
                        currentType[0],
                        fen,
                        currentCategory[0],
                        titleInput.getText().toString().trim(),
                        noteInput.getText().toString().trim(),
                        ParsedRecord.STATUS_PENDING)
                        .withAccountId(currentAccountId[0])
                        .withLedgerId(currentLedgerId[0]);
                listener.onConfirm(edited, restoreButtons);
            }
        });
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, dp(ctx, 44), 1.6f);
        btnRow.addView(confirmBtn, cbp);

        card.addView(btnRow, brp);

        // Wrap in ScrollView so small screens or open IME never clip inputs or action buttons
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(card, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private static String resolveInitialAccountId(ParsedRecord record, List<LedgerCodec.AccountOption> accounts) {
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

    private static EditText styledInput(Context ctx, String hint, String value) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setTextColor(Color.parseColor("#2B211B"));
        et.setHintTextColor(Color.parseColor("#9C8D82"));
        et.setSingleLine(true);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(roundBg(Color.parseColor("#F6EFE6"), 12, ctx));
        return et;
    }

    private static Button makeBtn(Context ctx, String text, String bgHex, String fgHex) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.parseColor(fgHex));
        b.setBackground(roundBg(Color.parseColor(bgHex), 14, ctx));
        b.setStateListAnimator(null);
        return b;
    }
}

