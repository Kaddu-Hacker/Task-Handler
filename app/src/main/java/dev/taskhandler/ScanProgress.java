package dev.taskhandler;

import android.os.SystemClock;

/** One inventory is written at a time. UI reads immutable samples without waiting on SQLite. */
final class ScanProgress {
    static final class Sample {
        final String phase;
        final int position,total,folders;
        final long checked,start;
        Sample(String phase,int position,int total,int folders,long checked,long start) {
            this.phase=phase; this.position=position; this.total=total; this.folders=folders;
            this.checked=checked; this.start=start;
        }
    }
    static volatile Sample latest;
    private String phase="";
    private int position,total=-1,folders;
    private long checked,last,start=SystemClock.elapsedRealtime();
    void phase(String name,int size) { phase=name; position=0; total=size; publish(true); }
    void folder() { folders++; publish(false); }
    void entry() { position++; checked++; publish(position==total); }
    private void publish(boolean force) {
        long now=SystemClock.elapsedRealtime();
        if (force || now-last>=160) { latest=new Sample(phase,position,total,folders,checked,start); last=now; }
    }
}
