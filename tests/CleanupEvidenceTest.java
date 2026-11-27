package dev.taskhandler;

/** Host checks for evidence that gates the irreversible batch action. */
public final class CleanupEvidenceTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }

    public static void main(String[] args) {
        String id = "app.revanced.android.photos:id/free_up_button";
        String button = "android.widget.Button";
        check(CleanupService.readyButton(id, button, true, true));
        check(!CleanupService.readyButton(id, button, false, true));
        check(!CleanupService.readyButton(id, button, true, false));
        check(!CleanupService.readyButton(id, "android.widget.ProgressBar", true, true));
        check(!CleanupService.readyButton("com.google.android.apps.photos:id/free_up_button", button, true, true));
        check(!CleanupService.readyButton("app.revanced.android.photos:id/delete", button, true, true));
        check(!CleanupService.readyButton(null, null, true, true));

        String assurance = "These items are already safely backed up in your chosen quality. Learn more";
        check(CleanupService.sameMessage(assurance.replace("Learn more", "Learn\u00a0more"), assurance));
        check(!CleanupService.sameMessage("100%", assurance));
        check(!CleanupService.sameMessage("Backup complete", assurance));
        check(!CleanupService.sameMessage("These items are not backed up", assurance));
        check(!CleanupService.sameMessage("", assurance));
        check(!CleanupService.sameMessage("", ""));
        System.out.println("13 cleanup evidence checks passed.");
    }
}
