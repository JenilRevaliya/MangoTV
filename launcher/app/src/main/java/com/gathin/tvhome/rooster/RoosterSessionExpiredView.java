package com.gathin.tvhome.rooster;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * TV Session Time Up lock screen matching the Play Rooster reference layout:
 *  - Orange -> yellow -> lime-green glowing rounded frame around the TV edge
 *  - Top-left: Rooster badge + stacked PLAY / ROOSTER + divider + globe icon + playrooster.in
 *  - Left column: Platform/TV pill, 3D game cover (or empty disc), GAME title, SESSION timing,
 *    PLAYERS full name + "+ N Players", glowing lock box + SESSION TIME UP / PLEASE CONTACT THE COUNTER
 *  - Right column: Review us on Google + 5 golden stars + lime corner-bracketed QR code +
 *    lime reward pill (fetched snack/drink image or gift icon + "Free <Item>") + T&C Apply
 */
public class RoosterSessionExpiredView extends FrameLayout {
    private static final int COLOR_BG = Color.parseColor("#0A0A0D");
    private static final int COLOR_ORANGE = Color.parseColor("#F97316");
    private static final int COLOR_LIME = Color.parseColor("#A3E635");
    private static final int COLOR_YELLOW = Color.parseColor("#FACC15");
    private static final int COLOR_HAIRLINE = Color.parseColor("#2A2A32");
    private static final int COLOR_MUTED = Color.parseColor("#A1A1AA");

    private final TextView platformText;
    private final TextView tvLabelText;
    private final ImageView gameCoverImage;
    private final EmptyDiscView emptyDiscView;
    private final TextView gameTitleText;
    private final TextView sessionTimeText;
    private final TextView playersNameText;
    private final TextView playersExtraText;
    private final ImageView qrImageView;
    private final TextView qrPlaceholderText;
    private final LinearLayout rewardPill;
    private final ImageView rewardItemImage;
    private final GiftIconView rewardGiftIcon;
    private final TextView rewardTitleText;
    private final TextView tcText;

    public RoosterSessionExpiredView(Context context, SessionState.Snapshot snap) {
        super(context);
        setBackground(new AmbientFrameDrawable());

        // Glowing orange-to-lime rounded frame around the entire TV edge
        addView(new GradientFrameBorderView(context, dp(4), dp(20)), new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(44), dp(30), dp(44), dp(28));
        addView(outer, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // --- TOP-LEFT HEADER: Logo + stacked PLAY / ROOSTER + vertical rule + globe + playrooster.in ---
        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        RoosterBadgeView badge = new RoosterBadgeView(context);
        headerRow.addView(badge, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout wordmark = new LinearLayout(context);
        wordmark.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wmLp.leftMargin = dp(10);

        TextView playTxt = new TextView(context);
        playTxt.setText("PLAY");
        playTxt.setTextColor(Color.WHITE);
        playTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        playTxt.setTypeface(Typeface.DEFAULT_BOLD);
        playTxt.setLetterSpacing(0.08f);
        playTxt.setIncludeFontPadding(false);
        wordmark.addView(playTxt);

        TextView roosterTxt = new TextView(context);
        roosterTxt.setText("ROOSTER\u2122");
        roosterTxt.setTextColor(Color.WHITE);
        roosterTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        roosterTxt.setTypeface(Typeface.DEFAULT_BOLD);
        roosterTxt.setLetterSpacing(0.04f);
        roosterTxt.setIncludeFontPadding(false);
        wordmark.addView(roosterTxt);
        headerRow.addView(wordmark, wmLp);

        View topDivider = new View(context);
        topDivider.setBackgroundColor(Color.parseColor("#3F3F46"));
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(dp(1), dp(26));
        tdLp.leftMargin = dp(18);
        tdLp.rightMargin = dp(18);
        headerRow.addView(topDivider, tdLp);

        headerRow.addView(new GlobeIconView(context), new LinearLayout.LayoutParams(dp(18), dp(18)));

        TextView domainTxt = new TextView(context);
        domainTxt.setText("playrooster.in");
        domainTxt.setTextColor(Color.parseColor("#D4D4D8"));
        domainTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        domainTxt.setTypeface(Typeface.DEFAULT_BOLD);
        domainTxt.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams domLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        domLp.leftMargin = dp(8);
        headerRow.addView(domainTxt, domLp);

        outer.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- MAIN 2-COLUMN BODY ---
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(16);
        outer.addView(body, bodyLp);

        // ================= LEFT COLUMN (~58%) =================
        LinearLayout leftCol = new LinearLayout(context);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setPadding(0, dp(6), dp(28), 0);
        body.addView(leftCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.58f));

        // White Platform + TV Pill
        LinearLayout stationPill = new LinearLayout(context);
        stationPill.setOrientation(LinearLayout.HORIZONTAL);
        stationPill.setGravity(Gravity.CENTER_VERTICAL);
        stationPill.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#F4F4F5"));
        pillBg.setCornerRadius(dp(10));
        stationPill.setBackground(pillBg);

        platformText = new TextView(context);
        platformText.setText("PS5");
        platformText.setTextColor(Color.parseColor("#09090B"));
        platformText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        platformText.setTypeface(Typeface.DEFAULT_BOLD);
        platformText.setLetterSpacing(0.06f);
        stationPill.addView(platformText);

        View pillRule = new View(context);
        pillRule.setBackgroundColor(Color.parseColor("#CBD5E1"));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(1), dp(20));
        prLp.leftMargin = dp(16);
        prLp.rightMargin = dp(16);
        stationPill.addView(pillRule, prLp);

        tvLabelText = new TextView(context);
        tvLabelText.setText(nonEmpty(snap.stationLabel, "TV 01"));
        tvLabelText.setTextColor(Color.parseColor("#09090B"));
        tvLabelText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvLabelText.setTypeface(Typeface.DEFAULT_BOLD);
        stationPill.addView(tvLabelText);

        leftCol.addView(stationPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Center hero row: Game Cover Case + Metadata
        LinearLayout heroRow = new LinearLayout(context);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        heroLp.topMargin = dp(18);
        heroLp.bottomMargin = dp(16);
        leftCol.addView(heroRow, heroLp);

        // 3D metallic cover frame
        FrameLayout coverFrame = new FrameLayout(context);
        GradientDrawable caseBg = new GradientDrawable();
        caseBg.setCornerRadius(dp(14));
        caseBg.setColor(Color.parseColor("#18181B"));
        caseBg.setStroke(dp(2), Color.parseColor("#52525B"));
        coverFrame.setBackground(caseBg);
        coverFrame.setPadding(dp(4), dp(4), dp(4), dp(4));
        coverFrame.setClipToOutline(true);

        emptyDiscView = new EmptyDiscView(context);
        coverFrame.addView(emptyDiscView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        gameCoverImage = new ImageView(context);
        gameCoverImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        gameCoverImage.setVisibility(View.GONE);
        coverFrame.addView(gameCoverImage, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams cfLp = new LinearLayout.LayoutParams(dp(168), dp(224));
        heroRow.addView(coverFrame, cfLp);

        // Metadata stack right of cover
        LinearLayout metaStack = new LinearLayout(context);
        metaStack.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        msLp.leftMargin = dp(26);
        heroRow.addView(metaStack, msLp);

        TextView gameEyebrow = new TextView(context);
        gameEyebrow.setText("GAME");
        gameEyebrow.setTextColor(COLOR_MUTED);
        gameEyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        gameEyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        gameEyebrow.setLetterSpacing(0.14f);
        metaStack.addView(gameEyebrow);

        gameTitleText = new TextView(context);
        gameTitleText.setText(nonEmpty(snap.gameTitle, "Open Session"));
        gameTitleText.setTextColor(Color.WHITE);
        gameTitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        gameTitleText.setTypeface(Typeface.DEFAULT_BOLD);
        gameTitleText.setMaxLines(2);
        gameTitleText.setEllipsize(TextUtils.TruncateAt.END);
        metaStack.addView(gameTitleText);

        View orangeBar = new View(context);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(COLOR_ORANGE);
        barBg.setCornerRadius(dp(4));
        orangeBar.setBackground(barBg);
        LinearLayout.LayoutParams obLp = new LinearLayout.LayoutParams(dp(52), dp(4));
        obLp.topMargin = dp(8);
        obLp.bottomMargin = dp(20);
        metaStack.addView(orangeBar, obLp);

        // SESSION row
        LinearLayout sessionRow = createMetaRow(context, new CalendarIconView(context), "SESSION");
        sessionTimeText = new TextView(context);
        sessionTimeText.setText("\u2014");
        sessionTimeText.setTextColor(Color.WHITE);
        sessionTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        sessionTimeText.setTypeface(Typeface.DEFAULT_BOLD);
        sessionRow.addView(sessionTimeText);
        metaStack.addView(sessionRow);

        View rowGap = new View(context);
        metaStack.addView(rowGap, new LinearLayout.LayoutParams(dp(1), dp(14)));

        // PLAYERS row
        LinearLayout playersRow = createMetaRow(context, new UsersIconView(context), "PLAYERS");
        playersNameText = new TextView(context);
        playersNameText.setText("Guest Player");
        playersNameText.setTextColor(Color.WHITE);
        playersNameText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        playersNameText.setTypeface(Typeface.DEFAULT_BOLD);
        playersNameText.setMaxLines(1);
        playersNameText.setEllipsize(TextUtils.TruncateAt.END);
        playersRow.addView(playersNameText);

        playersExtraText = new TextView(context);
        playersExtraText.setTextColor(Color.parseColor("#D4D4D8"));
        playersExtraText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        playersExtraText.setVisibility(View.GONE);
        LinearLayout.LayoutParams peLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        peLp.leftMargin = dp(8);
        playersRow.addView(playersExtraText, peLp);
        metaStack.addView(playersRow);

        // Bottom-left Lock Footer
        LinearLayout lockFooter = new LinearLayout(context);
        lockFooter.setOrientation(LinearLayout.HORIZONTAL);
        lockFooter.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout lockBox = new FrameLayout(context);
        GradientDrawable lockBoxBg = new GradientDrawable();
        lockBoxBg.setCornerRadius(dp(14));
        lockBoxBg.setColor(Color.parseColor("#2A1408"));
        lockBoxBg.setStroke(dp(2), COLOR_ORANGE);
        lockBox.setBackground(lockBoxBg);
        lockBox.addView(new LockGlyphView(context), new LayoutParams(dp(34), dp(34), Gravity.CENTER));
        lockFooter.addView(lockBox, new LinearLayout.LayoutParams(dp(58), dp(58)));

        View lockDivider = new View(context);
        lockDivider.setBackgroundColor(Color.parseColor("#3F3F46"));
        LinearLayout.LayoutParams ldLp = new LinearLayout.LayoutParams(dp(1), dp(46));
        ldLp.leftMargin = dp(18);
        ldLp.rightMargin = dp(18);
        lockFooter.addView(lockDivider, ldLp);

        LinearLayout lockCopy = new LinearLayout(context);
        lockCopy.setOrientation(LinearLayout.VERTICAL);

        TextView timeUpTitle = new TextView(context);
        SpannableString span = new SpannableString("SESSION TIME UP");
        span.setSpan(new ForegroundColorSpan(Color.WHITE), 0, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(COLOR_ORANGE), 13, 15, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        timeUpTitle.setText(span);
        timeUpTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        timeUpTitle.setTypeface(Typeface.DEFAULT_BOLD);
        timeUpTitle.setLetterSpacing(0.03f);
        timeUpTitle.setIncludeFontPadding(false);
        lockCopy.addView(timeUpTitle);

        TextView contactSub = new TextView(context);
        contactSub.setText("PLEASE CONTACT THE COUNTER");
        contactSub.setTextColor(Color.parseColor("#A1A1AA"));
        contactSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        contactSub.setTypeface(Typeface.DEFAULT_BOLD);
        contactSub.setLetterSpacing(0.22f);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = dp(4);
        lockCopy.addView(contactSub, csLp);

        lockFooter.addView(lockCopy);
        leftCol.addView(lockFooter, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- CENTER VERTICAL HAIRLINE ---
        View vDivider = new View(context);
        vDivider.setBackgroundColor(COLOR_HAIRLINE);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
        vdLp.topMargin = dp(12);
        vdLp.bottomMargin = dp(12);
        body.addView(vDivider, vdLp);

        // ================= RIGHT COLUMN (~42%) =================
        LinearLayout rightCol = new LinearLayout(context);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setGravity(Gravity.CENTER_HORIZONTAL);
        rightCol.setPadding(dp(28), 0, 0, 0);
        body.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.42f));

        TextView reviewEyebrow = new TextView(context);
        reviewEyebrow.setText("Review us on");
        reviewEyebrow.setTextColor(Color.WHITE);
        reviewEyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        reviewEyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        rightCol.addView(reviewEyebrow);

        TextView googleTitle = new TextView(context);
        googleTitle.setText("Google");
        googleTitle.setTextColor(Color.WHITE);
        googleTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
        googleTitle.setTypeface(Typeface.DEFAULT_BOLD);
        googleTitle.setIncludeFontPadding(false);
        rightCol.addView(googleTitle);

        // 5 Golden Stars
        LinearLayout starsRow = new LinearLayout(context);
        starsRow.setOrientation(LinearLayout.HORIZONTAL);
        starsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(6);
        srLp.bottomMargin = dp(14);
        for (int i = 0; i < 5; i++) {
            StarView star = new StarView(context, COLOR_YELLOW);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(24), dp(24));
            sLp.leftMargin = dp(3);
            sLp.rightMargin = dp(3);
            starsRow.addView(star, sLp);
        }
        rightCol.addView(starsRow, srLp);

        // QR Box with Lime Corner Brackets
        FrameLayout qrFrame = new FrameLayout(context);
        qrFrame.setPadding(dp(12), dp(12), dp(12), dp(12));
        qrFrame.addView(new QrCornerBracketsView(context, COLOR_LIME, dp(4), dp(26)), new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout qrWhiteBox = new FrameLayout(context);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setColor(Color.WHITE);
        qrBg.setCornerRadius(dp(10));
        qrWhiteBox.setBackground(qrBg);
        qrWhiteBox.setPadding(dp(8), dp(8), dp(8), dp(8));

        qrImageView = new ImageView(context);
        qrImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrWhiteBox.addView(qrImageView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        qrPlaceholderText = new TextView(context);
        qrPlaceholderText.setText("Review QR\nNot Set");
        qrPlaceholderText.setTextColor(Color.parseColor("#52525B"));
        qrPlaceholderText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        qrPlaceholderText.setTypeface(Typeface.DEFAULT_BOLD);
        qrPlaceholderText.setGravity(Gravity.CENTER);
        qrWhiteBox.addView(qrPlaceholderText, new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        qrFrame.addView(qrWhiteBox, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        rightCol.addView(qrFrame, new LinearLayout.LayoutParams(dp(196), dp(196)));

        // Lime Reward Pill
        rewardPill = new LinearLayout(context);
        rewardPill.setOrientation(LinearLayout.HORIZONTAL);
        rewardPill.setGravity(Gravity.CENTER_VERTICAL);
        rewardPill.setPadding(dp(16), dp(10), dp(18), dp(10));
        GradientDrawable rwBg = new GradientDrawable();
        rwBg.setColor(Color.parseColor("#11160C"));
        rwBg.setStroke(dp(2), COLOR_LIME);
        rwBg.setCornerRadius(dp(12));
        rewardPill.setBackground(rwBg);
        rewardPill.setVisibility(View.GONE);

        FrameLayout rewardIconHolder = new FrameLayout(context);
        rewardGiftIcon = new GiftIconView(context, COLOR_LIME);
        rewardIconHolder.addView(rewardGiftIcon, new LayoutParams(dp(30), dp(30), Gravity.CENTER));
        rewardItemImage = new ImageView(context);
        rewardItemImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        rewardItemImage.setVisibility(View.GONE);
        rewardItemImage.setClipToOutline(true);
        GradientDrawable imgBg = new GradientDrawable();
        imgBg.setCornerRadius(dp(8));
        imgBg.setColor(Color.parseColor("#1F2937"));
        rewardItemImage.setBackground(imgBg);
        rewardIconHolder.addView(rewardItemImage, new LayoutParams(dp(36), dp(36), Gravity.CENTER));
        rewardPill.addView(rewardIconHolder, new LinearLayout.LayoutParams(dp(38), dp(38)));

        View rwRule = new View(context);
        rwRule.setBackgroundColor(Color.parseColor("#3F4A36"));
        LinearLayout.LayoutParams rwrLp = new LinearLayout.LayoutParams(dp(1), dp(32));
        rwrLp.leftMargin = dp(14);
        rwrLp.rightMargin = dp(14);
        rewardPill.addView(rwRule, rwrLp);

        LinearLayout rwCopy = new LinearLayout(context);
        rwCopy.setOrientation(LinearLayout.VERTICAL);

        rewardTitleText = new TextView(context);
        rewardTitleText.setTextColor(Color.WHITE);
        rewardTitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        rewardTitleText.setTypeface(Typeface.DEFAULT_BOLD);
        rewardTitleText.setMaxLines(1);
        rewardTitleText.setEllipsize(TextUtils.TruncateAt.END);
        rwCopy.addView(rewardTitleText);

        TextView rwSub = new TextView(context);
        rwSub.setText("REVIEW & COLLECT AT COUNTER");
        rwSub.setTextColor(Color.parseColor("#D4D4D8"));
        rwSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        rwSub.setTypeface(Typeface.DEFAULT_BOLD);
        rwSub.setLetterSpacing(0.09f);
        rwCopy.addView(rwSub);

        rewardPill.addView(rwCopy);

        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rpLp.topMargin = dp(18);
        rightCol.addView(rewardPill, rpLp);

        // T&C Apply footer
        LinearLayout tcRow = new LinearLayout(context);
        tcRow.setOrientation(LinearLayout.HORIZONTAL);
        tcRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.topMargin = dp(10);

        View tcLeft = new View(context);
        tcLeft.setBackgroundColor(Color.parseColor("#3F3F46"));
        tcRow.addView(tcLeft, new LinearLayout.LayoutParams(0, dp(1), 1f));

        tcText = new TextView(context);
        tcText.setText("T&C Apply");
        tcText.setTextColor(Color.parseColor("#A1A1AA"));
        tcText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tcText.setPadding(dp(10), 0, dp(10), 0);
        tcRow.addView(tcText);

        View tcRight = new View(context);
        tcRight.setBackgroundColor(Color.parseColor("#3F3F46"));
        tcRow.addView(tcRight, new LinearLayout.LayoutParams(0, dp(1), 1f));

        rightCol.addView(tcRow, tcLp);
    }

    public void loadLiveContext() {
        RoosterImageAndQrHelper.fetchSessionContextAsync(getContext(), this::applyContextData);
    }

    private void applyContextData(RoosterImageAndQrHelper.SessionContextData data) {
        if (data == null) return;
        platformText.setText(nonEmpty(data.platform, "PS5"));
        tvLabelText.setText(nonEmpty(data.tvLabel, "TV 01"));

        if (data.hasSession) {
            if (!data.gameTitle.isEmpty()) {
                gameTitleText.setText(data.gameTitle);
            } else {
                gameTitleText.setText("Open Session");
            }
            if (RoosterImageAndQrHelper.isSafeHttpsUrl(data.gameCoverUrl)) {
                RoosterImageAndQrHelper.loadBitmapAsync(data.gameCoverUrl, 400, new RoosterImageAndQrHelper.BitmapCallback() {
                    @Override
                    public void onLoaded(Bitmap bitmap) {
                        gameCoverImage.setImageBitmap(bitmap);
                        gameCoverImage.setVisibility(View.VISIBLE);
                        emptyDiscView.setVisibility(View.GONE);
                    }

                    @Override
                    public void onError() {
                        gameCoverImage.setVisibility(View.GONE);
                        emptyDiscView.setVisibility(View.VISIBLE);
                    }
                });
            } else {
                gameCoverImage.setVisibility(View.GONE);
                emptyDiscView.setVisibility(View.VISIBLE);
            }

            String range = formatTimeRange(data.startTimeIso, data.endTimeIso);
            sessionTimeText.setText(range);

            playersNameText.setText(nonEmpty(data.customerName, "Guest Player"));
            if (data.additionalPlayersCount > 0) {
                String suffix = data.additionalPlayersCount == 1 ? "+ 1 Player" : "+ " + data.additionalPlayersCount + " Players";
                playersExtraText.setText(suffix);
                playersExtraText.setVisibility(View.VISIBLE);
            } else {
                playersExtraText.setVisibility(View.GONE);
            }
        }

        // Auto-generated Google Review QR code
        if (RoosterImageAndQrHelper.isSafeHttpsUrl(data.googleReviewUrl)) {
            Bitmap qr = RoosterImageAndQrHelper.generateQrBitmap(data.googleReviewUrl, 360);
            if (qr != null) {
                qrImageView.setImageBitmap(qr);
                qrImageView.setVisibility(View.VISIBLE);
                qrPlaceholderText.setVisibility(View.GONE);
            }
        } else {
            qrImageView.setVisibility(View.GONE);
            qrPlaceholderText.setVisibility(View.VISIBLE);
        }

        // Free Review Reward Pill
        if ("NONE".equalsIgnoreCase(data.reviewRewardType) || data.reviewRewardLabel.trim().isEmpty()) {
            rewardPill.setVisibility(View.GONE);
            tcText.setVisibility(View.INVISIBLE);
        } else {
            rewardTitleText.setText("Free " + data.reviewRewardLabel.trim());
            rewardPill.setVisibility(View.VISIBLE);
            tcText.setVisibility(View.VISIBLE);
            if ("PRODUCT".equalsIgnoreCase(data.reviewRewardType)
                    && RoosterImageAndQrHelper.isSafeHttpsUrl(data.reviewRewardImageUrl)) {
                RoosterImageAndQrHelper.loadBitmapAsync(data.reviewRewardImageUrl, 128, new RoosterImageAndQrHelper.BitmapCallback() {
                    @Override
                    public void onLoaded(Bitmap bitmap) {
                        rewardItemImage.setImageBitmap(bitmap);
                        rewardItemImage.setVisibility(View.VISIBLE);
                        rewardGiftIcon.setVisibility(View.GONE);
                    }

                    @Override
                    public void onError() {
                        rewardItemImage.setVisibility(View.GONE);
                        rewardGiftIcon.setVisibility(View.VISIBLE);
                    }
                });
            } else {
                rewardItemImage.setVisibility(View.GONE);
                rewardGiftIcon.setVisibility(View.VISIBLE);
            }
        }
    }

    private LinearLayout createMetaRow(Context ctx, View icon, String label) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(COLOR_MUTED);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setLetterSpacing(0.10f);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(dp(74), ViewGroup.LayoutParams.WRAP_CONTENT);
        lblLp.leftMargin = dp(10);
        row.addView(lbl, lblLp);

        View vLine = new View(ctx);
        vLine.setBackgroundColor(Color.parseColor("#3F3F46"));
        LinearLayout.LayoutParams vlLp = new LinearLayout.LayoutParams(dp(1), dp(20));
        vlLp.rightMargin = dp(12);
        row.addView(vLine, vlLp);
        return row;
    }

    private static String formatTimeRange(String startIso, String endIso) {
        Date start = parseIso(startIso);
        Date end = parseIso(endIso);
        if (start == null && end == null) return "\u2014";
        SimpleDateFormat out = new SimpleDateFormat("hh:mm a", Locale.US);
        out.setTimeZone(TimeZone.getDefault());
        String s = start != null ? out.format(start) : "?";
        String e = end != null ? out.format(end) : "?";
        return s + " \u2013 " + e;
    }

    private static Date parseIso(String iso) {
        if (iso == null || iso.trim().isEmpty()) return null;
        String clean = iso.trim();
        String[] patterns = new String[]{
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"
        };
        for (String p : patterns) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(p, Locale.US);
                sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
                return sdf.parse(clean);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static String nonEmpty(String value, String fallback) {
        return (value == null || value.trim().isEmpty()) ? fallback : value.trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // --- Custom minimal vector views (zero external asset dependencies) ---

    private static final class AmbientFrameDrawable extends GradientDrawable {
        AmbientFrameDrawable() {
            super(Orientation.TL_BR, new int[]{
                    Color.parseColor("#2B1105"),
                    COLOR_BG,
                    Color.parseColor("#0B0D09"),
                    Color.parseColor("#10170A")
            });
        }
    }

    private static final class GradientFrameBorderView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int strokePx;
        private final int radiusPx;

        GradientFrameBorderView(Context ctx, int strokePx, int radiusPx) {
            super(ctx);
            this.strokePx = strokePx;
            this.radiusPx = radiusPx;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{COLOR_ORANGE, COLOR_YELLOW, COLOR_LIME, Color.parseColor("#22C55E")},
                    new float[]{0f, 0.35f, 0.75f, 1f},
                    Shader.TileMode.CLAMP
            ));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float half = strokePx / 2f;
            canvas.drawRoundRect(new RectF(half, half, getWidth() - half, getHeight() - half), radiusPx, radiusPx, paint);
        }
    }

    private static final class RoosterBadgeView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);

        RoosterBadgeView(Context ctx) {
            super(ctx);
            fill.setColor(COLOR_ORANGE);
            inner.setColor(Color.parseColor("#0A0A0D"));
            inner.setStyle(Paint.Style.STROKE);
            inner.setStrokeWidth(4f);
            inner.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) * 0.48f;
            canvas.drawCircle(w / 2f, h / 2f, r, fill);
            // Stylized crest + beak silhouette
            Path p = new Path();
            p.moveTo(w * 0.32f, h * 0.70f);
            p.lineTo(w * 0.32f, h * 0.34f);
            p.lineTo(w * 0.56f, h * 0.34f);
            p.quadTo(w * 0.68f, h * 0.34f, w * 0.68f, h * 0.46f);
            p.quadTo(w * 0.68f, h * 0.58f, w * 0.52f, h * 0.58f);
            p.lineTo(w * 0.32f, h * 0.58f);
            p.moveTo(w * 0.52f, h * 0.58f);
            p.lineTo(w * 0.68f, h * 0.72f);
            canvas.drawPath(p, inner);
        }
    }

    private static final class GlobeIconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlobeIconView(Context ctx) {
            super(ctx);
            p.setColor(Color.parseColor("#A1A1AA"));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.4f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) * 0.42f;
            canvas.drawCircle(cx, cy, r, p);
            canvas.drawOval(new RectF(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r), p);
            canvas.drawLine(cx - r, cy, cx + r, cy, p);
        }
    }

    private static final class EmptyDiscView extends View {
        private final Paint outer = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);

        EmptyDiscView(Context ctx) {
            super(ctx);
            outer.setStyle(Paint.Style.FILL);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(Color.parseColor("#52525B"));
            ring.setStrokeWidth(3f);
            center.setColor(Color.parseColor("#0A0A0D"));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) * 0.36f;
            outer.setShader(new LinearGradient(
                    cx - r, cy - r, cx + r, cy + r,
                    new int[]{Color.parseColor("#3F3F46"), Color.parseColor("#18181B"), Color.parseColor("#52525B")},
                    null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, outer);
            canvas.drawCircle(cx, cy, r, ring);
            canvas.drawCircle(cx, cy, r * 0.28f, center);
            canvas.drawCircle(cx, cy, r * 0.28f, ring);
        }
    }

    private static final class CalendarIconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        CalendarIconView(Context ctx) {
            super(ctx);
            p.setColor(Color.parseColor("#D4D4D8"));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.6f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            canvas.drawRoundRect(new RectF(w * 0.14f, h * 0.22f, w * 0.86f, h * 0.88f), 4f, 4f, p);
            canvas.drawLine(w * 0.14f, h * 0.44f, w * 0.86f, h * 0.44f, p);
            canvas.drawLine(w * 0.32f, h * 0.12f, w * 0.32f, h * 0.30f, p);
            canvas.drawLine(w * 0.68f, h * 0.12f, w * 0.68f, h * 0.30f, p);
        }
    }

    private static final class UsersIconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        UsersIconView(Context ctx) {
            super(ctx);
            p.setColor(Color.parseColor("#D4D4D8"));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            canvas.drawCircle(w * 0.38f, h * 0.34f, w * 0.16f, p);
            canvas.drawArc(new RectF(w * 0.12f, h * 0.54f, w * 0.64f, h * 1.05f), 180f, 180f, false, p);
            canvas.drawCircle(w * 0.70f, h * 0.38f, w * 0.12f, p);
            canvas.drawArc(new RectF(w * 0.54f, h * 0.58f, w * 0.90f, h * 0.98f), 200f, 140f, false, p);
        }
    }

    private static final class LockGlyphView extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);

        LockGlyphView(Context ctx) {
            super(ctx);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(5f);
            stroke.setColor(COLOR_ORANGE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(COLOR_ORANGE);
            hole.setColor(Color.parseColor("#2A1408"));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            canvas.drawArc(new RectF(w * 0.28f, h * 0.10f, w * 0.72f, h * 0.56f), 180f, 180f, false, stroke);
            canvas.drawRoundRect(new RectF(w * 0.18f, h * 0.42f, w * 0.82f, h * 0.88f), 6f, 6f, fill);
            canvas.drawCircle(w * 0.5f, h * 0.63f, w * 0.07f, hole);
        }
    }

    private static final class StarView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        StarView(Context ctx, int color) {
            super(ctx);
            p.setColor(color);
            p.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float outer = Math.min(cx, cy) * 0.92f;
            float inner = outer * 0.42f;
            Path path = new Path();
            for (int i = 0; i < 10; i++) {
                double angle = Math.toRadians(i * 36 - 90);
                float r = (i % 2 == 0) ? outer : inner;
                float x = (float) (cx + Math.cos(angle) * r);
                float y = (float) (cy + Math.sin(angle) * r);
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            canvas.drawPath(path, p);
        }
    }

    private static final class QrCornerBracketsView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int lenPx;

        QrCornerBracketsView(Context ctx, int color, int strokePx, int lenPx) {
            super(ctx);
            this.lenPx = lenPx;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(strokePx);
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), l = lenPx, o = 3f;
            // Top-left
            canvas.drawLine(o, o, o + l, o, p);
            canvas.drawLine(o, o, o, o + l, p);
            // Top-right
            canvas.drawLine(w - o, o, w - o - l, o, p);
            canvas.drawLine(w - o, o, w - o, o + l, p);
            // Bottom-left
            canvas.drawLine(o, h - o, o + l, h - o, p);
            canvas.drawLine(o, h - o, o, h - o - l, p);
            // Bottom-right
            canvas.drawLine(w - o, h - o, w - o - l, h - o, p);
            canvas.drawLine(w - o, h - o, w - o, h - o - l, p);
        }
    }

    private static final class GiftIconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GiftIconView(Context ctx, int color) {
            super(ctx);
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.2f);
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            canvas.drawRoundRect(new RectF(w * 0.14f, h * 0.34f, w * 0.86f, h * 0.50f), 3f, 3f, p);
            canvas.drawRoundRect(new RectF(w * 0.20f, h * 0.50f, w * 0.80f, h * 0.88f), 3f, 3f, p);
            canvas.drawLine(w * 0.50f, h * 0.34f, w * 0.50f, h * 0.88f, p);
            canvas.drawOval(new RectF(w * 0.26f, h * 0.16f, w * 0.50f, h * 0.34f), p);
            canvas.drawOval(new RectF(w * 0.50f, h * 0.16f, w * 0.74f, h * 0.34f), p);
        }
    }
}
