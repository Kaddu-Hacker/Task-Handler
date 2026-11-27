package dev.taskhandler;

import java.util.Locale;

/** Evidence from one explicit bulk share. All timestamps use uptime, as do accessibility events. */
final class ShareEvidence {
    static final int UNKNOWN = 0, SUCCESS = 1, ERROR = 2;
    static final long GRACE = 120000;
    private long submitted = -1, messageAt = -1, returned = -1;
    private int message;
    private boolean ambiguous;

    static boolean accountMatches(String expected, CharSequence selected) {
        return selected != null && !expected.trim().isEmpty() &&
            expected.trim().toLowerCase(Locale.ROOT).equals(selected.toString().trim().toLowerCase(Locale.ROOT));
    }
    static boolean buttonMatches(String visible,String resource,Locale locale) {
        return !resource.isEmpty() && (CleanupService.sameMessage(visible,resource) ||
            CleanupService.sameMessage(visible,resource.toUpperCase(locale)));
    }
    boolean pressed() { return submitted >= 0; }
    void submit(long time) { if (!pressed()) submitted = time; }
    void invalidate() { ambiguous = true; }
    void returned(long time) { if (returned < 0) returned = time; }

    void toast(String pkg, String type, String text, String success, String error, long time) {
        if (!CleanupService.PHOTOS.equals(pkg) || !"android.widget.Toast".equals(type) || !pressed() || time < submitted) return;
        int result = CleanupService.sameMessage(text, success) ? SUCCESS :
            CleanupService.sameMessage(text, error) ? ERROR : UNKNOWN;
        if (result == UNKNOWN) return;
        if (message != UNKNOWN && message != result) invalidate();
        if (message == UNKNOWN) { message = result; messageAt = time; }
    }

    String reason() {
        if (ambiguous) return "Photos reported conflicting activity or results. Originals kept.";
        if (!pressed()) return "The verified Upload action was not observed for this batch. Originals kept.";
        return "Photos returned without a matching completion message within two minutes. Originals kept.";
    }
    int outcome() {
        if (ambiguous || returned < 0 || messageAt < 0 || Math.abs(returned - messageAt) > GRACE) return UNKNOWN;
        return message;
    }
}
