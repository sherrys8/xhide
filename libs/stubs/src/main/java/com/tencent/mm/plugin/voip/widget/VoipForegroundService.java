package com.tencent.mm.plugin.voip.widget;

import android.content.Intent;
import android.os.IBinder;

/**
 * CompileOnly name holder for WeChat's VoIP foreground service. The hook resolves onStartCommand
 * reflectively on the real runtime class; the stub only has to let the class literal compile.
 * Extending android.app.Service keeps `stopSelf()` callable on the captured instance, and onBind is
 * overridden because a concrete Service subclass must implement it.
 */
public class VoipForegroundService extends android.app.Service {

    @Override
    public IBinder onBind(Intent intent) {
        throw new RuntimeException("Stub!");
    }
}
