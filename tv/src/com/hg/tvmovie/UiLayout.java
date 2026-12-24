package com.hg.tvmovie;

/**
 * TV safe-area layout math (v1.7). Real TVs overscan/crop edges, so every
 * overlay (banner, panel, settings, clock, loading pill) lives inside a
 * 5% safe margin. Pure Java so the geometry is unit-testable: banner and
 * loading pill must never overlap, panel rows are single-line fixed height.
 */
public class UiLayout {
    public static final float SAFE_PCT = 0.05f;      // 5% overscan margin
    // v1.9: banner has a FIXED height (logo+title/sub left, now/next right).
    // v1.8 budgeted 116dp but the real stacked banner was ~132dp tall, so
    // the loading pill overlapped it on the TV. Fixed height = exact math.
    public static final int BANNER_H_DP = 132;       // fixed banner height
    public static final int PILL_GAP_DP = 16;        // gap pill <-> banner
    public static final int BANNER_LOGO_W_DP = 128;  // banner logo box (good size)
    public static final int BANNER_LOGO_H_DP = 76;
    public static final int ROW_H_DP = 64;           // channel row incl. margin
    public static final int ROW_MARGIN_DP = 6;
    public static final int LOGO_W_DP = 60;          // panel row logo box
    public static final int LOGO_H_DP = 44;
    public static final int DOT_DP = 8;              // status dot diameter
    public static final int RAIL_W_DP = 124;         // category rail width
    public static final int COL_GAP_DP = 12;

    /** Horizontal safe margin in dp for a screen width in dp. */
    public static int safeXDp(int widthDp) {
        return Math.max(40, Math.round(widthDp * SAFE_PCT));
    }

    /** Vertical safe margin in dp for a screen height in dp. */
    public static int safeYDp(int heightDp) {
        return Math.max(24, Math.round(heightDp * SAFE_PCT));
    }

    /** Bottom margin of the banner = vertical safe margin. */
    public static int bannerBottomDp(int heightDp) { return safeYDp(heightDp); }

    /** Bottom margin of the loading pill: strictly above the banner. */
    public static int pillBottomDp(int heightDp) {
        return safeYDp(heightDp) + BANNER_H_DP + PILL_GAP_DP;
    }

    /** Panel width: 50% of screen but never crossing the safe area. */
    public static int panelWidthDp(int widthDp) {
        int w = Math.round(widthDp * 0.50f);
        return Math.min(w, widthDp - 2 * safeXDp(widthDp));
    }

    /** EPG card width: 34% of screen, inside safe area. */
    public static int epgWidthDp(int widthDp) {
        int w = Math.round(widthDp * 0.34f);
        return Math.min(w, widthDp - 2 * safeXDp(widthDp));
    }

    /** Settings card width/height inside safe area. */
    public static int settingsWidthDp(int widthDp) {
        int w = Math.round(widthDp * 0.48f);
        return Math.min(w, widthDp - 2 * safeXDp(widthDp));
    }
    public static int settingsHeightDp(int heightDp) {
        return heightDp - 2 * safeYDp(heightDp);
    }

    // v1.10 center-card budget: the update dialog's buttons were pushed
    // below the card by a long notes body (user saw no update option).
    // Card = padding + title + SCROLLABLE body (capped) + hint + buttons
    // pinned at the bottom. Body cap makes overflow mathematically
    // impossible at any screen height / button count.
    public static final int CENTER_PAD_V_DP = 52;    // 26 top + 26 bottom
    public static final int CENTER_TITLE_H_DP = 44;  // 26sp title + gap
    public static final int CENTER_BUTTON_H_DP = 56; // row + margin, per button
    public static final int CENTER_HINT_H_DP = 26;   // scroll hint line
    public static final int CENTER_GAPS_DP = 16;     // body/hint/button gaps

    /** Center card max height: inside the vertical safe area. */
    public static int centerCardMaxHeightDp(int heightDp) {
        return heightDp - 2 * safeYDp(heightDp);
    }

    /** Scrollable body cap so title + hint + pinned buttons always fit. */
    public static int centerBodyMaxHeightDp(int heightDp, int buttonCount) {
        int fixed = CENTER_PAD_V_DP + CENTER_TITLE_H_DP + CENTER_HINT_H_DP
                + CENTER_GAPS_DP + Math.max(1, buttonCount) * CENTER_BUTTON_H_DP;
        return Math.max(72, centerCardMaxHeightDp(heightDp) - fixed);
    }

    /** Total card height for a given (uncapped) body height. */
    public static int centerCardHeightDp(int heightDp, int buttonCount, int bodyHeightDp) {
        int body = Math.min(bodyHeightDp, centerBodyMaxHeightDp(heightDp, buttonCount));
        int total = CENTER_PAD_V_DP + CENTER_TITLE_H_DP + body + CENTER_HINT_H_DP
                + CENTER_GAPS_DP + Math.max(1, buttonCount) * CENTER_BUTTON_H_DP;
        return Math.min(total, centerCardMaxHeightDp(heightDp));
    }

    /** Channel-name text width inside a panel row (must stay positive). */
    public static int rowTextWidthDp(int panelWidthDp) {
        int inner = panelWidthDp - 24 - 20;             // panel padding L/R
        int chanCol = inner - RAIL_W_DP - COL_GAP_DP;   // channel column
        return chanCol - 10 - 12 - LOGO_W_DP - 20 - 48; // row pad, logo, gap, right badge col
    }

    // v1.1 big-poster home (Netflix/Apple TV style): slim rail + hero
    // showcase + horizontal rows of LARGE posters.
    public static final int NAV_RAIL_W_DP = 92;      // slim icon+text rail
    public static final int NAV_RAIL_COLLAPSED_W_DP = 48; // slim icon strip (v1.5: breathes via spacing/glow, not width)
    public static final int POSTER_CARD_W_DP = 140;  // v3.0 card width, row anchored bottom
    public static final int POSTER_H_DP = 180;       // large poster image
    public static final int POSTER_TEXT_H_DP = 30;   // title under poster
    public static final int ROW_TITLE_H_DP = 0;     // v2.1 pills replace row title
    public static final int HOME_STATUS_H_DP = 0; // v3.9 hint line removed

    // v2.3 fixed hero budget: badge+title+meta+synopsis(2 lines)+play
    // button each own a FIXED height, so a long synopsis can never
    // squeeze the play button into a thin line again.
    public static final int HERO_BADGE_H_DP = 52; // v4.0 artistic text only, no glass box
    public static final int COVER_MODAL_W_DP = 880;
    public static final int COVER_MODAL_H_DP = 480;
    public static final int COVER_MODAL_POSTER_W_DP = 300;
    public static final int HERO_TITLE_H_DP = 64; // v3.7 logo art taller slot
    public static final int HERO_META_H_DP = 18;
    public static final int HERO_SYNOPSIS_H_DP = 46;  // v8.7 2 full lines
    public static final int HERO_PLAY_H_DP = 0; // v3.9 play button removed
    public static final int HERO_GAPS_DP = 14; // v3.7 budget synopsis+logo
    public static final int HERO_TOP_PAD_DP = 46; // v4.0 hero title/synopsis visibly DOWN (user: 没变)

    /** Hero height = sum of the fixed blocks (never content-driven). */
    public static int heroHeightDp(int heightDp) {
        int fixed = HERO_TOP_PAD_DP + HERO_BADGE_H_DP + HERO_TITLE_H_DP
                + HERO_META_H_DP + HERO_SYNOPSIS_H_DP + HERO_PLAY_H_DP
                + HERO_GAPS_DP;
        return Math.min(fixed, Math.max(190, heightDp - 290));
    }

    /**
     * v2.3 home budget: hero + status + one wave row (card height plus
     * the full wave span, reserved so sunk titles never clip) fits.
     */
    public static int homeContentHeightDp(int heightDp) {
        return heroHeightDp(heightDp) + HOME_STATUS_H_DP
                + posterRowHeightDp() + WAVE_UP_DP + WAVE_DOWN_DP;
    }

    /** Detail backdrop hero height. */
    public static int detailHeroHeightDp(int heightDp) {
        return Math.max(260, Math.min(330, Math.round(heightDp * 0.56f)));
    }

    /** One full poster row height (title + card + margins). */
    public static int posterRowHeightDp() {
        return ROW_TITLE_H_DP + POSTER_H_DP + POSTER_TEXT_H_DP + 28;
    }

    /** Rows viewport height under the hero; must show >=1 full row. */
    public static int rowsAreaHeightDp(int heightDp) {
        return heightDp - heroHeightDp(heightDp) - HOME_STATUS_H_DP;
    }

    // v2.0: single-row home + right-aligned uncropped hero poster +
    // idle fullscreen showcase.
    public static final int IDLE_SHOWCASE_MS = 30000; // v8.2 30s idle (10s too fast)
    public static final int IDLE_ROTATE_MS = 20000; // v8.2 20s rotation

    /** v4.6 idle manual LEFT/RIGHT index with wrap. Pure, tested. */
    public static int idleStepIndex(int idx, int delta, int size) {
        if (size <= 0) return 0;
        int n = (idx + delta) % size;
        return n < 0 ? n + size : n;
    }
    public static final int BACKDROP_DEBOUNCE_MS = 40; // v3.6 cached swaps bypass debounce entirely
    public static final int TMDB_PREFETCH_N = 12; // v3.8 upload audit: 20-title burst caused ACK upload alarm
    public static final int PREFETCH_STAGGER_MS = 200; // v8.21.05 faster neighbour art (pool-bounded)
    public static final long NEGATIVE_CACHE_MS = 45 * 1000L; // v3.9 covers blank: short floor, visible retry bypasses

    /** Human bytes for 网络诊断. Pure. */
    public static String formatBytes(long bytes) {
        if (bytes < 0) return "未知";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb);
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }
    // v3.6 bottom fade stops (evenly spaced top->bottom): backdrop
    // art/text dissolves into theme base before the poster-row zone
    // so posters/titles never visually overlap backdrop lettering.
    // v3.7 posters ALWAYS full color (v3.6 fading reverted, user
    // correction); instead the RAIL fades light/translucent when the
    // poster row covers it (focus on content), normal in rail focus.
    public static final float POSTER_FULL_ALPHA = 1f;
    public static final float RAIL_FADE_ALPHA = 0.35f;
    public static final int RAIL_FADE_MS = 300;
    public static final int[] BOTTOM_FADE_ALPHAS =
            {0x1A, 0x00, 0x00, 0x0D, 0x33, 0x66, 0x99, 0xC2, 0xE0, 0xF5};
    public static final int HERO_POSTER_W_DP = 190;

    /** Hero poster width: portrait, full hero height, never stretched. */
    public static int heroPosterWidthDp(int heroHeightDp) {
        return Math.max(120, Math.min(HERO_POSTER_W_DP,
                Math.round(heroHeightDp * 0.72f)));
    }

    // v2.2 sharp hero poster: right side, full screen height, uncropped.
    // Portrait poster at 540dp height is ~360dp wide (2:3); cap so the
    // text block keeps room. Wave offsets for the poster row.
    public static final int HERO_SHARP_W_DP = 380;
    // v2.3 stronger wave: selected poster fully revealed, raised well
    // above the row; every other poster sinks about half a card so the
    // selected one clearly stands out. Span is reserved in the layout.
    public static final int WAVE_UP_DP = 36;    // v2.6 selected rises fully
    public static final int WAVE_DOWN_DP = 0;   // others never sink/shrink
    public static final int WAVE_MS = 180; // v8.21.05 snappier focus wave
    public static final float WAVE_SCALE = 1.06f;

    /** v2.6 wave: offset by distance from selected (dp, negative=up).
     *  Selected -36, neighbours -18/-8, rest 0. Nobody shrinks/sinks. */
    public static int waveOffsetDp(int distance) {
        int d = Math.abs(distance);
        if (d == 0) return -36;
        if (d == 1) return -18;
        if (d == 2) return -8;
        return 0;
    }

    /** v2.6 explicit poster index move, clamped (no focus search). */
    public static int posterMove(int col, int delta, int size) {
        if (size <= 0) return 0;
        return Math.max(0, Math.min(size - 1, col + delta));
    }

    /** v3.6 hero follows the SELECTED poster in poster/play/interface
     *  zones (UP to play must not reset hero to first title). Pure. */
    public static boolean heroUsesSelection(int focusZone) {
        return focusZone == 2 || focusZone == 5 || focusZone == 6; // v8.4 top bar keeps selection
    }

    /** v2.6 entering poster row: remembered index, default 0. */
    public static int posterEnterIndex(Integer remembered, int size) {
        if (size <= 0) return 0;
        int m = remembered == null ? 0 : remembered.intValue();
        return Math.max(0, Math.min(size - 1, m));
    }

    public static int heroSharpWidthDp(int screenWidthDp) {
        return Math.min(HERO_SHARP_W_DP, Math.round(screenWidthDp * 0.42f));
    }

    // v2.4 poster row sized to the screen: ~6.5 posters visible in the
    // content width (collapsed rail + row paddings excluded), titles
    // fully inside the card, safe margins kept at 1920x1080 and
    // 1280x720 (both 960x540dp at TV density, math is width-driven).
    public static final float POSTERS_VISIBLE = 5.6f; // v3.0 ~140dp cards
    public static final int POSTER_CARD_MARGIN_DP = 6;
    public static final int ROW_PAD_L_DP = 36; // v3.7 safe inset, no cut feeling
    public static final int ROW_PAD_R_DP = 52; // v3.7 safe inset

    /** Card width so ~6.5 cards fill the content width exactly. */
    public static int posterCardWidthDp(int screenWidthDp,
                                        boolean railCollapsed) {
        int rail = railCollapsed ? NAV_RAIL_COLLAPSED_W_DP : NAV_RAIL_W_DP;
        int content = screenWidthDp - rail - ROW_PAD_L_DP - ROW_PAD_R_DP;
        int slot = Math.round(content / POSTERS_VISIBLE);
        return Math.max(110, Math.min(POSTER_CARD_W_DP,
                slot - 2 * POSTER_CARD_MARGIN_DP));
    }

    /** Poster image height for a card width (inner 2:3-ish art). */
    public static int posterImageHeightDp(int cardWidthDp) {
        int inner = Math.max(60, cardWidthDp - 14);
        return Math.round(inner * 1.32f);
    }

    /** Visible poster count for a screen width (test: ~6.5). */
    public static float postersVisible(int screenWidthDp,
                                       boolean railCollapsed) {
        int rail = railCollapsed ? NAV_RAIL_COLLAPSED_W_DP : NAV_RAIL_W_DP;
        int content = screenWidthDp - rail - ROW_PAD_L_DP - ROW_PAD_R_DP;
        int slot = posterCardWidthDp(screenWidthDp, railCollapsed)
                + 2 * POSTER_CARD_MARGIN_DP;
        return (float) content / slot;
    }

    // v3.5 favorites/history poster-wall grid
    public static final int GRID_COLS = 6;
    /** Grid card width: GRID_COLS cards fill content width exactly. */
    public static int gridCardWidthDp(int screenWidthDp) {
        int content = screenWidthDp - NAV_RAIL_COLLAPSED_W_DP
                - ROW_PAD_L_DP - ROW_PAD_R_DP;
        int slot = content / GRID_COLS;
        return Math.max(96, slot - 2 * POSTER_CARD_MARGIN_DP);
    }
    /** Chunk count for n records in the grid. Pure. */
    public static int gridRows(int n) {
        return n <= 0 ? 0 : (n + GRID_COLS - 1) / GRID_COLS;
    }

    /** v3.7 hero text width: constrained with a generous right
     *  margin so synopsis wraps inside, never cut at the right. */
    public static final int HERO_TEXT_W_DP = 470;
    public static final int HERO_TEXT_RIGHT_MARGIN_DP = 120;
    public static int heroTextWidthDp(int widthDp) {
        int content = widthDp - NAV_RAIL_COLLAPSED_W_DP - 40
                - HERO_TEXT_RIGHT_MARGIN_DP;
        return Math.max(320, Math.min(HERO_TEXT_W_DP, content));
    }

}

