package dev.taskhandler;

import java.util.Locale;

/** Evidence from one explicit bulk share. All timestamps use uptime, as do accessibility events. */
final class ShareEvidence {
    static final int UNKNOWN = 0, SUCCESS = 1, ERROR = 2;
    static final long GRACE = 120000;
    private long submitted = -1, successAt = -1, errorAt = -1, returned = -1;
    private boolean ambiguous;

    static String clean(String text) {
        return text.replaceAll("[\\p{Cf}]", "").trim();
    }
    static boolean accountMatches(String expected, CharSequence selected) {
        return selected != null && !expected.trim().isEmpty() &&
            expected.trim().toLowerCase(Locale.ROOT).equals(clean(selected.toString()).toLowerCase(Locale.ROOT));
    }
    static boolean buttonMatches(String visible,String resource,Locale locale) {
        return !resource.isEmpty() && (CleanupService.sameMessage(visible,resource) ||
            CleanupService.sameMessage(visible,resource.toUpperCase(locale)));
    }
    static int fileCount(String visible) {
        int number=-1;
        boolean complete=false;
        for (int i=0;i<visible.length();) {
            int cp=visible.codePointAt(i); i+=Character.charCount(cp);
            int digit=Character.digit(cp,10);
            if (digit<0) {
                if (cp=='/' || cp=='%') return -1;
                if (number>=0) complete=true;
            } else {
                if (complete || number>999) return -1;
                number=Math.max(0,number)*10+digit;
            }
        }
        return number;
    }
    boolean pressed() { return submitted >= 0; }
    void submit(long time) { if (!pressed()) submitted = time; }
    void invalidate() { ambiguous = true; }
    void returned(long time) { if (returned < 0) returned = time; }

    static boolean toastClass(String name) {
        return "android.widget.Toast".equals(name) || "android.widget.Toast$TN".equals(name) ||
            name.endsWith(".ToastView") || name.endsWith(".ToastPresenter");
    }
    void toast(String pkg, String type, String text, String success, String error, long time,boolean allowStandalone) {
        if (!allowStandalone || !CleanupService.PHOTOS.equals(pkg) || !toastClass(type)) return;
        // Binder may deliver the visible toast before the button's click event. Attach it only after
        // the actual click timestamp, batch return and reporting package have all been checked.
        message(text,success,error,time);
    }
    private static String receiptText(String value) {
        return java.text.Normalizer.normalize(clean(value),java.text.Normalizer.Form.NFKC)
            .replaceAll("[\\p{Z}\\s]+"," ").trim().replaceFirst("[.!]+$","").trim().toLowerCase(Locale.ROOT);
    }
    static int classify(String value,String success,String error) {
        if (value==null || value.length()>512) return UNKNOWN;
        String text=receiptText(value);
        if (text.isEmpty()) return UNKNOWN;
        if (text.equals(receiptText(error)) || text.equals("upload failed") || text.equals("upload unsuccessful")) return ERROR;
        return text.equals(receiptText(success)) || text.equals("upload complete") || text.equals("upload successful") ? SUCCESS : UNKNOWN;
    }
    void message(String text,String success,String error,long time) {
        int result=classify(text,success,error);
        if (result==ERROR) errorAt=Math.max(errorAt,time);
        if (result==SUCCESS) successAt=Math.max(successAt,time);
    }
    private boolean matches(long time) {
        return pressed() && returned>=0 && time>=submitted && Math.abs(returned-time)<=GRACE;
    }

    String reason() {
        if (ambiguous || (matches(successAt) && matches(errorAt))) return "Photos reported conflicting activity or results. Originals kept.";
        if (!pressed()) return "The verified Upload action was not observed for this batch. Originals kept.";
        return "Photos returned without a matching completion message within two minutes. Originals kept.";
    }
    int outcome() {
        if (ambiguous) return UNKNOWN;
        boolean success=matches(successAt), error=matches(errorAt);
        if (success==error) return UNKNOWN;
        return success ? SUCCESS : ERROR;
    }
}
