package dev.taskhandler;

public final class ShareEvidenceTest {
    static final String TARGET = "app.revanced.android.photos", TOAST = "android.widget.Toast";
    static void check(boolean condition,String note) { if (!condition) throw new AssertionError(note); }
    static void message(ShareEvidence s,String pkg,String type,String text,long t) { s.record(ShareEvidence.classify(text,"Upload complete","Error, could not upload media"),t,ShareEvidence.textToast(pkg,type,false,false)); }
    public static void main(String[] args) {
        check(ShareEvidence.accountMatches("archive@example.invalid","ARCHIVE@example.invalid"),"saved account");
        check(!ShareEvidence.accountMatches("archive@example.invalid","other@example.invalid"),"different account");
        check(ShareEvidence.accountMatches("archive@example.invalid","\u2068archive@example.invalid\u2069"),"direction markers around account");
        check(!ShareEvidence.accountMatches("",""),"missing account");
        check(ShareEvidence.buttonMatches("UPLOAD","Upload",java.util.Locale.ENGLISH),"Android all-caps button");
        check(ShareEvidence.buttonMatches("Upload","Upload",java.util.Locale.ENGLISH),"standard upload button");
        check(!ShareEvidence.buttonMatches("RETRY UPLOAD","Upload",java.util.Locale.ENGLISH),"different action");
        check(ShareEvidence.fileCount("१२ फ़ाइलें")==12,"per-app language in the verified file-count field");
        check(ShareEvidence.fileCount("3 / 12")==-1 && ShareEvidence.fileCount("100%")==-1,"progress must not match selected file count");
        for (String message:new String[]{"UPLOAD COMPLETE!","Upload Successful","Upload  successful.","\u2068Upload complete\u2069"})
            check(ShareEvidence.classify(message,"Terminé","Échec")==ShareEvidence.SUCCESS,"success wording "+message);
        for (String message:new String[]{"Upload not complete","Upload successful for 3 of 9","Upload complete?","100%","Tap Upload","uploading"})
            check(ShareEvidence.classify(message,"Terminé","Échec")==ShareEvidence.UNKNOWN,"ambiguous wording "+message);
        check(ShareEvidence.classify("Échec","Terminé","Échec")==ShareEvidence.ERROR,"localized failure");
        check(ShareEvidence.textToast(TARGET,"android.widget.TextView",true,false),"OEM text toast with a generic view");
        check(!ShareEvidence.textToast(TARGET,TOAST,true,true),"notification payload must not authorize deletion");
        check(!ShareEvidence.textToast("com.android.systemui",TOAST,true,false),"unattributed system popup");
        ShareEvidence s=new ShareEvidence();
        message(s,TARGET,TOAST,"Upload complete",1); s.submit(5); s.returned(30);
        message(s,"com.google.android.apps.photos",TOAST,"Upload complete",25);
        message(s,TARGET,"android.widget.ProgressBar","Upload complete",25);
        message(s,TARGET,TOAST,"100%",25);
        check(s.outcome()==0,"unrelated, stale and progress events must keep files");
        message(s,TARGET,TOAST,"Upload complete",35); check(s.outcome()==1,"completion after return");
        message(s,TARGET,TOAST,"Error, could not upload media",36); check(s.outcome()==0,"conflicting messages");
        s=new ShareEvidence(); s.submit(9); message(s,TARGET,TOAST,"Error, could not upload media",30);
        check(s.outcome()==0,"failure without returning");
        s.returned(34); check(s.outcome()==2,"explicit failure is retryable");
        s=new ShareEvidence(); s.submit(3); message(s,TARGET,TOAST,"Upload complete",30); s.returned(ShareEvidence.GRACE+30001);
        check(s.outcome()==0,"unrelated later return");
        s=new ShareEvidence(); s.submit(10); s.returned(50);
        message(s,TARGET,TOAST,"Upload complete",28050); check(s.outcome()==1,"delayed confirmation after a fast return");
        s=new ShareEvidence(); s.submit(4); message(s,TARGET,TOAST,"Upload complete",50); s.invalidate(); s.returned(60);
        check(s.outcome()==0,"replacement window or interrupted service");
        s=new ShareEvidence(); message(s,TARGET,TOAST,"Upload complete",105); s.returned(110);
        check(s.outcome()==0,"toast with no attributable click");
        s.submit(100); check(s.outcome()==1,"out-of-order delivery of verified click and toast");
        s=new ShareEvidence(); s.submit(12); s.returned(36);
        s.record(ShareEvidence.SUCCESS,35,false);
        check(s.outcome()==0,"an unbound receipt after an unresolved batch must keep originals");
        s.record(ShareEvidence.SUCCESS,35,true);
        check(s.outcome()==1,"a receipt on the verified current upload window remains usable");
        System.out.println("Bulk share evidence checks passed.");
    }
}
