package com.hg.tvmovie;

/** v8.21.29 boss: white 正在查找弹幕 bar on detail AND
 * playback, despite Notify being all-glass since v8.21.28.
 * The text is in neither our sources nor the base jar
 * (verified by scanning program-base.jar): the interface
 * spider jar calls android.widget.Toast directly while it
 * searches danmaku for Result.danmaku, bypassing Notify.
 * Intercept at INotificationManager.enqueueToast in our
 * own process: danmaku-search noise is dropped (our glass
 * 正在匹配弹幕 tip covers it), every other spider toast
 * is rerouted to the glass tip. All other calls forward
 * untouched. Any failure leaves stock behaviour. */
public class ToastFilter {
    private static boolean installed = false;

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        try {
            unseal();
            Class<?> nm = Class.forName(
                    "android.app.NotificationManager");
            java.lang.reflect.Field f =
                    nm.getDeclaredField("sService");
            f.setAccessible(true);
            Object orig = f.get(null);
            if (orig == null) {
                // force service creation, then retry once
                try {
                    nm.getMethod("getService").invoke(null);
                } catch (Throwable ignored) {}
                orig = f.get(null);
            }
            if (orig == null) return;
            Class<?> iface = Class.forName(
                    "android.app.INotificationManager");
            if (!iface.isInstance(orig)) return;
            final Object target = orig;
            Object proxy = java.lang.reflect.Proxy
                    .newProxyInstance(
                    ToastFilter.class.getClassLoader(),
                    new Class<?>[]{iface},
                    (p, m, args) -> {
                        String name = m.getName();
                        if (name.startsWith("enqueueToast")
                                && args != null) {
                            String text = null;
                            for (Object a : args)
                                if (a instanceof CharSequence)
                                    text = a.toString();
                            if (text != null
                                    && !text.isEmpty()) {
                                if (isDmNoise(text))
                                    return null; // drop white bar
                                GlassToast.show(text);
                                return null; // glass, not white
                            }
                        }
                        try {
                            return m.invoke(target, args);
                        } catch (java.lang.reflect
                                .InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            f.set(null, proxy);
        } catch (Throwable ignored) {}
    }

    public static boolean isDmNoise(String t) {
        return t.contains("弹幕") && (t.contains("查找")
                || t.contains("搜索") || t.contains("匹配")
                || t.contains("加载中")
                || t.contains("正在"));
    }

    /** Hidden-API exemption for our own process only. */
    private static void unseal() {
        try {
            Class<?> vm = Class.forName(
                    "dalvik.system.VMRuntime");
            Object rt = vm.getMethod("getRuntime")
                    .invoke(null);
            vm.getMethod("setHiddenApiExemptions",
                    String[].class).invoke(rt,
                    (Object) new String[]{"L"});
        } catch (Throwable ignored) {}
    }
}
