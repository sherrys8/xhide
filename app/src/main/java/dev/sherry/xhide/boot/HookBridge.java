package dev.sherry.xhide.boot;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Param/callback/handle adapter over the legacy Xposed API.
 *
 * It exists because MethodHookParam is generic in Java but raw at the override site, so a Kotlin
 * caller cannot both read and write `result` without an unchecked cast. Keeping the cast here
 * leaves the whole feature layer typed.
 */
public final class HookBridge {

    private static final AtomicLong NEXT_ID = new AtomicLong(1);
    private static final String TAG_PREFIX = "xhide_hcb_";

    private HookBridge() {
    }

    public interface Param {
        @NonNull
        Member getMember();

        @Nullable
        Object getThisObject();

        @NonNull
        Object[] getArgs();

        @Nullable
        Object getResult();

        void setResult(@Nullable Object result);

        @Nullable
        Throwable getThrowable();

        void setThrowable(@Nullable Throwable throwable);

        @Nullable
        Object getExtra();

        void setExtra(@Nullable Object extra);
    }

    public interface Callback {
        void before(@NonNull Param param);

        void after(@NonNull Param param);
    }

    public static final class Handle {

        private final XC_MethodHook.Unhook unhook;
        private final Member member;
        private volatile boolean alive = true;

        Handle(@NonNull XC_MethodHook.Unhook unhook, @NonNull Member member) {
            this.unhook = unhook;
            this.member = member;
        }

        @NonNull
        public Member getMember() {
            return member;
        }

        public boolean isActive() {
            return alive;
        }

        public void unhook() {
            alive = false;
            unhook.unhook();
        }
    }

    public static Handle hook(@NonNull Member member, @NonNull Callback callback, int priority) {
        if (!(member instanceof Method) && !(member instanceof java.lang.reflect.Constructor)) {
            throw new IllegalArgumentException("only methods and constructors can be hooked: " + member);
        }
        CallbackHook hook = new CallbackHook(callback, priority);
        XC_MethodHook.Unhook unhook = XposedBridge.hookMethod(member, hook);
        if (unhook == null) {
            throw new UnsupportedOperationException("XposedBridge.hookMethod returned null for " + member);
        }
        return new Handle(unhook, member);
    }

    @Nullable
    public static Object callOriginal(@NonNull Method method, @Nullable Object thisObject,
                                      @NonNull Object[] args) throws Throwable {
        return XposedBridge.invokeOriginalMethod(method, thisObject, args);
    }

    private static final class CallbackHook extends XC_MethodHook {

        private final Callback callback;
        private final long id = NEXT_ID.getAndIncrement();

        CallbackHook(@NonNull Callback callback, int priority) {
            super(priority);
            this.callback = callback;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            ParamImpl wrapped = new ParamImpl(param);
            param.setObjectExtra(TAG_PREFIX + id, wrapped);
            callback.before(wrapped);
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            Object tag = param.getObjectExtra(TAG_PREFIX + id);
            if (!(tag instanceof ParamImpl)) {
                return;
            }
            ParamImpl wrapped = (ParamImpl) tag;
            callback.after(wrapped);
            wrapped.release();
            param.setObjectExtra(TAG_PREFIX + id, null);
        }
    }

    private static final class ParamImpl implements Param {

        private XC_MethodHook.MethodHookParam param;
        private Object extra;

        ParamImpl(@NonNull XC_MethodHook.MethodHookParam param) {
            this.param = param;
        }

        @NonNull
        @Override
        public Member getMember() {
            return require().method;
        }

        @Nullable
        @Override
        public Object getThisObject() {
            return require().thisObject;
        }

        @NonNull
        @Override
        public Object[] getArgs() {
            return require().args;
        }

        @Nullable
        @Override
        public Object getResult() {
            return require().getResult();
        }

        @Override
        public void setResult(@Nullable Object result) {
            require().setResult(result);
        }

        @Nullable
        @Override
        public Throwable getThrowable() {
            return require().getThrowable();
        }

        @Override
        public void setThrowable(@Nullable Throwable throwable) {
            require().setThrowable(throwable);
        }

        @Nullable
        @Override
        public Object getExtra() {
            return extra;
        }

        @Override
        public void setExtra(@Nullable Object extra) {
            this.extra = extra;
        }

        void release() {
            param = null;
            extra = null;
        }

        @NonNull
        private XC_MethodHook.MethodHookParam require() {
            if (param == null) {
                throw new IllegalStateException("hook param accessed after the call completed");
            }
            return param;
        }
    }
}
