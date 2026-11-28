package dev.taskhandler;

import android.content.Context;
import android.content.SharedPreferences;

final class Access {
    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("updates",Context.MODE_PRIVATE);
    }
}
