package com.tencent.mm.plugin.voip.widget;

/**
 * CompileOnly name holder for WeChat's VoIP foreground service. The hook resolves onStartCommand
 * reflectively on the real runtime class; the stub only has to let the class literal compile.
 * Extending android.app.Service keeps `stopSelf()` callable on the captured instance.
 */
public class VoipForegroundService extends android.app.Service {
}
