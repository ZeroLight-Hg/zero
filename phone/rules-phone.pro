# The proguard configuration file for the following section is /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/build/intermediates/aapt_proguard_file/leanbackArm64_v8aRelease/processLeanbackArm64_v8aReleaseResources/aapt_rules.txt
-keep class androidx.core.app.CoreComponentFactory { <init>(); }
-keep class androidx.core.content.FileProvider { <init>(); }
-keep class androidx.media.session.MediaButtonReceiver { <init>(); }
-keep class androidx.profileinstaller.ProfileInstallReceiver { <init>(); }
-keep class androidx.room.MultiInstanceInvalidationService { <init>(); }
-keep class androidx.startup.InitializationProvider { <init>(); }
-keep class cat.ereza.customactivityoncrash.activity.DefaultErrorActivity { <init>(); }
-keep class cat.ereza.customactivityoncrash.provider.CaocInitProvider { <init>(); }
-keep class com.android.cast.dlna.dmr.DLNARendererService { <init>(); }
-keep class com.fongmi.android.tv.App { <init>(); }
-keep class com.fongmi.android.tv.receiver.ActionReceiver { <init>(); }
-keep class com.fongmi.android.tv.receiver.BootReceiver { <init>(); }
-keep class com.fongmi.android.tv.service.PlaybackService { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.CastActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.CollectActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.CrashActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.FileActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.HomeActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.KeepActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.LiveActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.PushActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.SearchActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.SettingActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.SettingPlayerActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.VideoActivity { <init>(); }
-keep class com.fongmi.android.tv.ui.activity.VodActivity { <init>(); }
-keep class com.forcetech.service.P2PService { <init>(); }
-keep class com.forcetech.service.P3PService { <init>(); }
-keep class com.gsoft.mitv.MainActivity { <init>(); }
-keep class me.jessyan.autosize.InitProvider { <init>(); }
-keep class android.widget.Space { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.app.AlertController$RecycleListView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.view.menu.ActionMenuItemView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.view.menu.ExpandedMenuView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.view.menu.ListMenuItemView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ActionBarContainer { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ActionBarContextView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ActionBarOverlayLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ActionMenuView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ActivityChooserView$InnerLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.AlertDialogLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.AppCompatImageView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ButtonBarLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ContentFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.DialogTitle { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.FitWindowsFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.FitWindowsLinearLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.LinearLayoutCompat { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.SearchView$SearchAutoComplete { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.SwitchCompat { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.Toolbar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.appcompat.widget.ViewStubCompat { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.constraintlayout.helper.widget.Flow { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.constraintlayout.widget.ConstraintLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.coordinatorlayout.widget.CoordinatorLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.core.widget.NestedScrollView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.fragment.app.FragmentContainerView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.app.GuidedStepRootLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.transition.FadeAndShortSlide { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.transition.ParallaxTransition { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.transition.SlideKitkat { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.transition.SlideNoPropagation { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.BrowseFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.BrowseRowsFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.CheckableImageView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.ControlBar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.GuidanceStylingRelativeLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.GuidedActionEditText { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.GuidedActionItemContainer { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.GuidedActionsRelativeLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.HorizontalGridView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.MediaNowPlayingView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.MediaRowFocusView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.NonOverlappingFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.NonOverlappingLinearLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.NonOverlappingRelativeLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.NonOverlappingView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.PagingIndicator { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.PlaybackControlsRowView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.PlaybackTransportRowView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.ResizingTextView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.RowHeaderView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.ScaleFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.SearchBar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.SearchEditText { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.SearchOrbView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.SeekBar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.SpeechOrbView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.ThumbsBar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.TitleView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.VerticalGridView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.VideoSurfaceView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.leanback.widget.picker.DatePicker { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.media3.ui.AspectRatioFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.media3.ui.DefaultTimeBar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.media3.ui.PlayerView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.media3.ui.SubtitleView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.media3.ui.TrackSelectionView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.preference.UnPressableLinearLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.preference.internal.PreferenceImageView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.recyclerview.widget.RecyclerView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class androidx.swiperefreshlayout.widget.SwipeRefreshLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.airbnb.lottie.LottieAnimationView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomEditText { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomLeftRightLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomLiveListView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomMic { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomRecyclerView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomSearchView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomSeekView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomTitleView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomTypeView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomUpDownView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomVerticalGridView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.CustomViewPager { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.fongmi.android.tv.ui.custom.ProgressLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.appbar.MaterialToolbar { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.button.MaterialButton { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.button.MaterialButtonToggleGroup { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.checkbox.MaterialCheckBox { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.chip.Chip { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.datepicker.MaterialCalendarGridView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.divider.MaterialDivider { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.imageview.ShapeableImageView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.BaselineLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.CheckableImageButton { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.ClippableRoundedCornerLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.NavigationMenuItemView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.NavigationMenuView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.internal.TouchObserverFrameLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.progressindicator.CircularProgressIndicator { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.slider.Slider { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.snackbar.Snackbar$SnackbarLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.snackbar.SnackbarContentLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.textfield.TextInputEditText { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.textfield.TextInputLayout { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.textview.MaterialTextView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.timepicker.ChipTextInputComboView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.timepicker.ClockFaceView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.timepicker.ClockHandView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class com.google.android.material.timepicker.TimePickerView { <init>(android.content.Context, android.util.AttributeSet); }

-keep class master.flame.danmaku.ui.widget.DanmakuView { <init>(android.content.Context, android.util.AttributeSet); }


# End of content from /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/build/intermediates/aapt_proguard_file/leanbackArm64_v8aRelease/processLeanbackArm64_v8aReleaseResources/aapt_rules.txt
# The proguard configuration file for the following section is /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/build/intermediates/default_proguard_files/global/proguard-android-optimize.txt-8.13.2
# This is a configuration file for ProGuard.
# http://proguard.sourceforge.net/index.html#manual/usage.html
#
# Starting with version 2.2 of the Android plugin for Gradle, this file is distributed together with
# the plugin and unpacked at build-time. The files in $ANDROID_HOME are no longer maintained and
# will be ignored by new version of the Android plugin for Gradle.

# Optimizations: If you don't want to optimize, use the proguard-android.txt configuration file
# instead of this one, which turns off the optimization flags.
-allowaccessmodification

# Preserve some attributes that may be required for reflection.
-keepattributes AnnotationDefault,
                EnclosingMethod,
                InnerClasses,
                RuntimeVisibleAnnotations,
                RuntimeVisibleParameterAnnotations,
                RuntimeVisibleTypeAnnotations,
                Signature

-keep public class com.google.vending.licensing.ILicensingService
-keep public class com.android.vending.licensing.ILicensingService
-keep public class com.google.android.vending.licensing.ILicensingService
-dontnote com.android.vending.licensing.ILicensingService
-dontnote com.google.vending.licensing.ILicensingService
-dontnote com.google.android.vending.licensing.ILicensingService

# For native methods, see https://www.guardsquare.com/manual/configuration/examples#native
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep setters in Views so that animations can still work.
-keepclassmembers public class * extends android.view.View {
    void set*(***);
    *** get*();
}

# We want to keep methods in Activity that could be used in the XML attribute onClick.
-keepclassmembers class * extends android.app.Activity {
    public void *(android.view.View);
}

# For enumeration classes, see https://www.guardsquare.com/manual/configuration/examples#enumerations
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Preserve annotated Javascript interface methods.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# The support libraries contains references to newer platform versions.
# Don't warn about those in case this app is linking against an older
# platform version. We know about them, and they are safe.
-dontnote android.support.**
-dontnote androidx.**
-dontwarn android.support.**
-dontwarn androidx.**

# Understand the @Keep support annotation.
-keep class android.support.annotation.Keep

-keep @android.support.annotation.Keep class * {*;}

-keepclasseswithmembers class * {
    @android.support.annotation.Keep <methods>;
}

-keepclasseswithmembers class * {
    @android.support.annotation.Keep <fields>;
}

-keepclasseswithmembers class * {
    @android.support.annotation.Keep <init>(...);
}

# These classes are duplicated between android.jar and org.apache.http.legacy.jar.
-dontnote org.apache.http.**
-dontnote android.net.http.**

# These classes are duplicated between android.jar and core-lambda-stubs.jar.
-dontnote java.lang.invoke.**

# End of content from /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/build/intermediates/default_proguard_files/global/proguard-android-optimize.txt-8.13.2
# The proguard configuration file for the following section is /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/proguard-rules.pro
# TV
-keep class com.fongmi.quickjs.method.** { *; }
-keep class com.fongmi.android.tv.bean.** { *; }

# Gson
-keep class com.google.gson.** { *; }

# SimpleXML
-keep interface org.simpleframework.xml.core.Label { public *; }
-keep class * implements org.simpleframework.xml.core.Label { public *; }
-keep interface org.simpleframework.xml.core.Parameter { public *; }
-keep class * implements org.simpleframework.xml.core.Parameter { public *; }
-keep interface org.simpleframework.xml.core.Extractor { public *; }
-keep class * implements org.simpleframework.xml.core.Extractor { public *; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.Path <fields>; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.Root <fields>; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.Text <fields>; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.Element <fields>; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.Attribute <fields>; }
-keepclassmembers,allowobfuscation class * { @org.simpleframework.xml.ElementList <fields>; }

# OkHttp
-dontwarn okhttp3.**
-keep class okio.** { *; }
-keep class okhttp3.** { *; }

# CatVod
-keep class com.github.catvod.Proxy { *; }
-keep class com.github.catvod.crawler.** { *; }
-keep class * extends com.github.catvod.crawler.Spider

# Cling
-dontwarn javax.**
-dontwarn sun.net.**
-dontwarn java.awt.**
-dontwarn com.sun.net.**
-dontwarn org.ietf.jgss.**
-keep class javax.xml.** { *; }
-keep class org.fourthline.cling.** { *; }

# Jianpian
-keep class com.p2p.** { *; }

# Nano
-keep class fi.iki.elonen.** { *; }

# NewPipeExtractor
-keep class javax.script.** { *; }
-keep class jdk.dynalink.** { *; }
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-dontwarn com.google.re2j.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# Sardine
-keep class com.thegrizzlylabs.sardineandroid.** { *; }

# TVBus
-keep class com.tvbus.engine.** { *; }

# XunLei
-keep class com.xunlei.downloadlib.** { *; }

# Zxing
-keep class com.google.zxing.** { *; }
# End of content from /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/proguard-rules.pro
# The proguard configuration file for the following section is /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/proguard-rules-media.pro
-dontwarn android.content.res.**
-dontwarn org.checkerframework.**
-dontwarn kotlin.annotations.jvm.**
-dontwarn java.lang.ClassValue
-dontwarn java.lang.SafeVarargs
-dontwarn sun.misc.Unsafe
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn org.ietf.jgss.**
-dontwarn org.kxml2.io.**
-dontwarn org.xmlpull.v1.**
-dontwarn org.slf4j.impl.StaticLoggerBinder
-dontwarn org.conscrypt.**
-dontwarn javax.**
-dontwarn okio.**

-keep class org.xmlpull.** { *; }
-keepclassmembers class org.xmlpull.** { *; }

-keepclassmembernames class com.google.common.base.Function { *; }

-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class androidx.media3.decoder.VideoDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.DecoderInputBuffer { *; }
-keep class androidx.media3.decoder.av1.Dav1dDecoder { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.mpegh** { *; }

-keepclassmembers class androidx.media3.datasource.RawResourceDataSource {
  public static android.net.Uri buildRawResourceUri(int);
}

-dontnote androidx.media3.datasource.rtmp.RtmpDataSource
-keepclassmembers class androidx.media3.datasource.rtmp.RtmpDataSource {
  <init>();
}

-dontnote androidx.media3.decoder.vp9.LibvpxVideoRenderer
-keepclassmembers class androidx.media3.decoder.vp9.LibvpxVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}

-dontnote androidx.media3.decoder.av1.Libdav1dVideoRenderer
-keepclassmembers class androidx.media3.decoder.av1.Libdav1dVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}

-dontnote androidx.media3.decoder.ffmpeg.ExperimentalFfmpegVideoRenderer
-keepclassmembers class androidx.media3.decoder.ffmpeg.ExperimentalFfmpegVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}

-dontnote androidx.media3.decoder.opus.LibopusAudioRenderer
-keepclassmembers class androidx.media3.decoder.opus.LibopusAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.decoder.flac.LibflacAudioRenderer
-keepclassmembers class androidx.media3.decoder.flac.LibflacAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.decoder.iamf.LibiamfAudioRenderer
-keepclassmembers class androidx.media3.decoder.iamf.LibiamfAudioRenderer {
  <init>(android.content.Context, android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
-keepclassmembers class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.decoder.midi.MidiRenderer
-keepclassmembers class androidx.media3.decoder.midi.MidiRenderer {
  <init>(android.content.Context, android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.decoder.mpegh.MpeghAudioRenderer
-keepclassmembers class androidx.media3.decoder.mpegh.MpeghAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

-dontnote androidx.media3.exoplayer.dash.offline.DashDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.dash.offline.DashDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}

-dontnote androidx.media3.exoplayer.hls.offline.HlsDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.hls.offline.HlsDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}

-dontnote androidx.media3.exoplayer.smoothstreaming.offline.SsDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.smoothstreaming.offline.SsDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}

-dontnote androidx.media3.exoplayer.dash.DashMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.dash.DashMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}

-dontnote androidx.media3.exoplayer.hls.HlsMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.hls.HlsMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}

-dontnote androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}

-dontnote androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory {
  <init>();
}

-if class * implements androidx.media3.exoplayer.ExoPlayer {
    public void setVideoEffects(java.util.List);
}
-keepclasseswithmembers class androidx.media3.effect.SingleInputVideoGraph$Factory {
  <init>(androidx.media3.common.VideoFrameProcessor$Factory);
}

-if class * implements androidx.media3.exoplayer.ExoPlayer {
    public void setVideoEffects(java.util.List);
}
-keepclasseswithmembers class androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder {
  <init>();
  androidx.media3.effect.DefaultVideoFrameProcessor$Factory build();
  androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder setEnableReplayableCache(boolean);
}

-dontnote androidx.media3.effect.SingleInputVideoGraph$Factory
-dontnote androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder

-dontnote androidx.media3.decoder.flac.FlacExtractor
-keepclassmembers class androidx.media3.decoder.flac.FlacExtractor {
  <init>(int);
}

-dontnote androidx.media3.decoder.flac.FlacLibrary
-keepclassmembers class androidx.media3.decoder.flac.FlacLibrary {
  public static boolean isAvailable();
}

-dontnote androidx.media3.decoder.midi.MidiExtractor
-keepclassmembers class androidx.media3.decoder.midi.MidiExtractor {
  <init>();
}

-dontnote androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView
-keepclassmembers class androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView {
  <init>(android.content.Context);
}

-dontnote androidx.media3.exoplayer.video.VideoDecoderGLSurfaceView
-keepclassmembers class androidx.media3.exoplayer.video.VideoDecoderGLSurfaceView {
  <init>(android.content.Context);
}

-keepnames class androidx.media3.exoplayer.ExoPlayer {}
-keepclassmembers class androidx.media3.exoplayer.ExoPlayer {
  void setImageOutput(androidx.media3.exoplayer.image.ImageOutput);
  void setScrubbingModeEnabled(boolean);
  boolean isScrubbingModeEnabled();
}

-keepclasseswithmembers class androidx.media3.exoplayer.image.ImageOutput {
  void onImageAvailable(long, android.graphics.Bitmap);
}

-keepnames class androidx.media3.transformer.CompositionPlayer {}
-keepclassmembers class androidx.media3.transformer.CompositionPlayer {
  void setScrubbingModeEnabled(boolean);
  boolean isScrubbingModeEnabled();
}

-dontnote androidx.appcompat.app.AlertDialog.Builder
-keepclassmembers class androidx.appcompat.app.AlertDialog$Builder {
  <init>(android.content.Context, int);
  public android.content.Context getContext();
  public androidx.appcompat.app.AlertDialog$Builder setTitle(java.lang.CharSequence);
  public androidx.appcompat.app.AlertDialog$Builder setView(android.view.View);
  public androidx.appcompat.app.AlertDialog$Builder setPositiveButton(int, android.content.DialogInterface$OnClickListener);
  public androidx.appcompat.app.AlertDialog$Builder setNegativeButton(int, android.content.DialogInterface$OnClickListener);
  public androidx.appcompat.app.AlertDialog create();
}

-dontnote android.support.v7.app.AlertDialog.Builder
-keepclassmembers class android.support.v7.app.AlertDialog$Builder {
  <init>(android.content.Context, int);
  public android.content.Context getContext();
  public android.support.v7.app.AlertDialog$Builder setTitle(java.lang.CharSequence);
  public android.support.v7.app.AlertDialog$Builder setView(android.view.View);
  public android.support.v7.app.AlertDialog$Builder setPositiveButton(int, android.content.DialogInterface$OnClickListener);
  public android.support.v7.app.AlertDialog$Builder setNegativeButton(int, android.content.DialogInterface$OnClickListener);
  public android.support.v7.app.AlertDialog create();
}
# End of content from /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/app/proguard-rules-media.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/54219182b12616473e9b13343302ea2d/transformed/jetified-lib-common-release/proguard.txt
# Proguard rules specific to the common module.

# Don't warn about checkerframework and Kotlin annotations
-dontwarn org.checkerframework.**
-dontwarn kotlin.annotations.jvm.**
-dontwarn javax.annotation.**

# From https://github.com/google/guava/wiki/UsingProGuardWithGuava
-dontwarn java.lang.ClassValue
-dontwarn java.lang.SafeVarargs
-dontwarn javax.lang.model.element.Modifier
-dontwarn sun.misc.Unsafe

# Don't warn about Guava's compile-only dependencies.
# These lines are needed for ProGuard but not R8.
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement

# Workaround for https://issuetracker.google.com/issues/112297269
# This is needed for ProGuard but not R8.
-keepclassmembernames class com.google.common.base.Function { *; }

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/54219182b12616473e9b13343302ea2d/transformed/jetified-lib-common-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/7707ad8038bd1a2dcc8f86300990d173/transformed/jetified-lib-datasource-release/proguard.txt
# Proguard rules specific to the DataSource module.

# Constant folding for resource integers may mean that a resource passed to this method appears to be unused. Keep the method to prevent this from happening.
-keepclassmembers class androidx.media3.datasource.RawResourceDataSource {
  public static android.net.Uri buildRawResourceUri(int);
}

# Constructors accessed via reflection in DefaultDataSource
-dontnote androidx.media3.datasource.rtmp.RtmpDataSource
-keepclassmembers class androidx.media3.datasource.rtmp.RtmpDataSource {
  <init>();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/7707ad8038bd1a2dcc8f86300990d173/transformed/jetified-lib-datasource-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/297e12ab8068762abba32454ce6eb195/transformed/jetified-lib-datasource-okhttp-release/proguard.txt
# Proguard rules specific to the OkHttp extension.

# Options specified by https://github.com/square/okhttp/blob/master/README.md
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/297e12ab8068762abba32454ce6eb195/transformed/jetified-lib-datasource-okhttp-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2164190be7d5be25a66612b0cda82d2c/transformed/jetified-lib-exoplayer-release/proguard.txt
# Proguard rules specific to the core module.

# Constructors accessed via reflection in DefaultRenderersFactory
-dontnote androidx.media3.decoder.vp9.LibvpxVideoRenderer
-keepclassmembers class androidx.media3.decoder.vp9.LibvpxVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}
-dontnote androidx.media3.decoder.av1.Libdav1dVideoRenderer
-keepclassmembers class androidx.media3.decoder.av1.Libdav1dVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}
-dontnote androidx.media3.decoder.ffmpeg.ExperimentalFfmpegVideoRenderer
-keepclassmembers class androidx.media3.decoder.ffmpeg.ExperimentalFfmpegVideoRenderer {
  <init>(long, android.os.Handler, androidx.media3.exoplayer.video.VideoRendererEventListener, int);
}
-dontnote androidx.media3.decoder.opus.LibopusAudioRenderer
-keepclassmembers class androidx.media3.decoder.opus.LibopusAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}
-dontnote androidx.media3.decoder.flac.LibflacAudioRenderer
-keepclassmembers class androidx.media3.decoder.flac.LibflacAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}
-dontnote androidx.media3.decoder.iamf.LibiamfAudioRenderer
-keepclassmembers class androidx.media3.decoder.iamf.LibiamfAudioRenderer {
  <init>(android.content.Context, android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}
-dontnote androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
-keepclassmembers class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}
-dontnote androidx.media3.decoder.midi.MidiRenderer
-keepclassmembers class androidx.media3.decoder.midi.MidiRenderer {
  <init>(android.content.Context, android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}
-dontnote androidx.media3.decoder.mpegh.MpeghAudioRenderer
-keepclassmembers class androidx.media3.decoder.mpegh.MpeghAudioRenderer {
  <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

# Constructors accessed via reflection in DefaultDownloaderFactory
-dontnote androidx.media3.exoplayer.dash.offline.DashDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.dash.offline.DashDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}
-dontnote androidx.media3.exoplayer.hls.offline.HlsDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.hls.offline.HlsDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}
-dontnote androidx.media3.exoplayer.smoothstreaming.offline.SsDownloader$Factory
-keepclassmembers class androidx.media3.exoplayer.smoothstreaming.offline.SsDownloader$Factory {
  <init>(androidx.media3.datasource.cache.CacheDataSource$Factory);
}

# Constructors accessed via reflection in DefaultMediaSourceFactory
-dontnote androidx.media3.exoplayer.dash.DashMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.dash.DashMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}
-dontnote androidx.media3.exoplayer.hls.HlsMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.hls.HlsMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}
-dontnote androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory {
  <init>(androidx.media3.datasource.DataSource$Factory);
}
-dontnote androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory
-keepclasseswithmembers class androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory {
  <init>();
}

# Conditional keeps for constructors and methods accessed via reflection in PlaybackVideoGraphWrapper
-if class * implements androidx.media3.exoplayer.ExoPlayer {
    public void setVideoEffects(java.util.List);
}
-keepclasseswithmembers class androidx.media3.effect.SingleInputVideoGraph$Factory {
  <init>(androidx.media3.common.VideoFrameProcessor$Factory);
}

-if class * implements androidx.media3.exoplayer.ExoPlayer {
    public void setVideoEffects(java.util.List);
}
-keepclasseswithmembers class androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder {
  <init>();
  androidx.media3.effect.DefaultVideoFrameProcessor$Factory build();
  androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder setEnableReplayableCache(boolean);
}

# These notes are independent of the keep rules
-dontnote androidx.media3.effect.SingleInputVideoGraph$Factory
-dontnote androidx.media3.effect.DefaultVideoFrameProcessor$Factory$Builder

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2164190be7d5be25a66612b0cda82d2c/transformed/jetified-lib-exoplayer-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2b18ec9ac6c37c3f4a075d78b1bdbc41/transformed/jetified-lib-extractor-release/proguard.txt
# Proguard rules specific to the extractor module.

# Methods accessed via reflection in DefaultExtractorsFactory
-dontnote androidx.media3.decoder.flac.FlacExtractor
-keepclassmembers class androidx.media3.decoder.flac.FlacExtractor {
  <init>(int);
}
-dontnote androidx.media3.decoder.flac.FlacLibrary
-keepclassmembers class androidx.media3.decoder.flac.FlacLibrary {
  public static boolean isAvailable();
}
-dontnote androidx.media3.decoder.midi.MidiExtractor
-keepclassmembers class androidx.media3.decoder.midi.MidiExtractor {
  <init>();
}

# Don't warn about checkerframework and Kotlin annotations
-dontwarn org.checkerframework.**
-dontwarn kotlin.annotations.jvm.**
-dontwarn javax.annotation.**

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2b18ec9ac6c37c3f4a075d78b1bdbc41/transformed/jetified-lib-extractor-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1301294a8da4bc9e783c774ba6e860df/transformed/jetified-lib-ui-release/proguard.txt
# Proguard rules specific to the UI module.

# Constructor method and classes accessed via reflection in PlayerView
-dontnote androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView
-keepclassmembers class androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView {
  <init>(android.content.Context);
}
-dontnote androidx.media3.exoplayer.video.VideoDecoderGLSurfaceView
-keepclassmembers class androidx.media3.exoplayer.video.VideoDecoderGLSurfaceView {
  <init>(android.content.Context);
}
-keepnames class androidx.media3.exoplayer.ExoPlayer {}
-keepclassmembers class androidx.media3.exoplayer.ExoPlayer {
  void setImageOutput(androidx.media3.exoplayer.image.ImageOutput);
  void setScrubbingModeEnabled(boolean);
  boolean isScrubbingModeEnabled();
}
-keepclasseswithmembers class androidx.media3.exoplayer.image.ImageOutput {
  void onImageAvailable(long, android.graphics.Bitmap);
}

-keepnames class androidx.media3.transformer.CompositionPlayer {}
-keepclassmembers class androidx.media3.transformer.CompositionPlayer {
  void setScrubbingModeEnabled(boolean);
  boolean isScrubbingModeEnabled();
}

# Constructor method accessed via reflection in TrackSelectionDialogBuilder
-dontnote androidx.appcompat.app.AlertDialog.Builder
-keepclassmembers class androidx.appcompat.app.AlertDialog$Builder {
  <init>(android.content.Context, int);
  public android.content.Context getContext();
  public androidx.appcompat.app.AlertDialog$Builder setTitle(java.lang.CharSequence);
  public androidx.appcompat.app.AlertDialog$Builder setView(android.view.View);
  public androidx.appcompat.app.AlertDialog$Builder setPositiveButton(int, android.content.DialogInterface$OnClickListener);
  public androidx.appcompat.app.AlertDialog$Builder setNegativeButton(int, android.content.DialogInterface$OnClickListener);
  public androidx.appcompat.app.AlertDialog create();
}
# Equivalent methods needed when the library is de-jetified.
-dontnote android.support.v7.app.AlertDialog.Builder
-keepclassmembers class android.support.v7.app.AlertDialog$Builder {
  <init>(android.content.Context, int);
  public android.content.Context getContext();
  public android.support.v7.app.AlertDialog$Builder setTitle(java.lang.CharSequence);
  public android.support.v7.app.AlertDialog$Builder setView(android.view.View);
  public android.support.v7.app.AlertDialog$Builder setPositiveButton(int, android.content.DialogInterface$OnClickListener);
  public android.support.v7.app.AlertDialog$Builder setNegativeButton(int, android.content.DialogInterface$OnClickListener);
  public android.support.v7.app.AlertDialog create();
}

# Don't warn about checkerframework and Kotlin annotations
-dontwarn org.checkerframework.**
-dontwarn kotlin.annotations.jvm.**
-dontwarn javax.annotation.**

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1301294a8da4bc9e783c774ba6e860df/transformed/jetified-lib-ui-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/46b791f17fdaa7ff7281a009d6bb21eb/transformed/jetified-lib-nextlib-release/proguard.txt
# This prevents the names of native methods from being obfuscated.
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class androidx.media3.decoder.VideoDecoderOutputBuffer {
    *;
}
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/46b791f17fdaa7ff7281a009d6bb21eb/transformed/jetified-lib-nextlib-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/chaquo/build/intermediates/consumer_proguard_dir/arm64_v8aRelease/exportArm64_v8aReleaseConsumerProguardFiles/lib0/proguard.txt
# Ensure all classes and methods used by Cython code are left alone by minifyEnabled.
-keep class com.chaquo.python.** { * ; }

# See get_sam in class.pxi.
-keep class kotlin.jvm.functions.** { * ; }
-keep class kotlin.jvm.internal.FunctionBase { * ; }
-keep class kotlin.reflect.KAnnotatedElement { *; }

# TODO: https://github.com/chaquo/chaquopy/issues/842
-dontwarn org.jetbrains.annotations.NotNull

# End of content from /home/hatch/workspace/projects/tv-movie-fongmi/tv-old/chaquo/build/intermediates/consumer_proguard_dir/arm64_v8aRelease/exportArm64_v8aReleaseConsumerProguardFiles/lib0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/0dbe67ff0b2234504461a3be95cfae2f/transformed/material-1.13.0/proguard.txt
# Copyright (C) 2015 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# CoordinatorLayout resolves the behaviors of its child components with reflection.
-keep public class * extends androidx.coordinatorlayout.widget.CoordinatorLayout$Behavior {
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>();
}

# Make sure we keep annotations for CoordinatorLayout's DefaultBehavior
-keepattributes RuntimeVisible*Annotation*

# Copyright (C) 2018 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# AppCompatViewInflater reads the viewInflaterClass theme attribute which then
# reflectively instantiates MaterialComponentsViewInflater using the no-argument
# constructor. We only need to keep this constructor and the class name if
# AppCompatViewInflater is also being kept.
-if class androidx.appcompat.app.AppCompatViewInflater
-keep class com.google.android.material.theme.MaterialComponentsViewInflater {
    <init>();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/0dbe67ff0b2234504461a3be95cfae2f/transformed/material-1.13.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/268d979823c8540f223393ce81915ec6/transformed/jetified-leanback-grid-1.0.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/268d979823c8540f223393ce81915ec6/transformed/jetified-leanback-grid-1.0.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/a85951f8f314d63033b8907b76c8e4a9/transformed/leanback-1.2.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/a85951f8f314d63033b8907b76c8e4a9/transformed/leanback-1.2.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/959a5ac840398dfd7f30f5dce74ccc15/transformed/preference-1.2.1/proguard.txt
# Copyright (C) 2015 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Preference objects are inflated via reflection
-keep public class androidx.preference.Preference {
    public <init>(android.content.Context, android.util.AttributeSet);
}
-keep public class * extends androidx.preference.Preference {
    public <init>(android.content.Context, android.util.AttributeSet);
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/959a5ac840398dfd7f30f5dce74ccc15/transformed/preference-1.2.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/26d6bad6aa8cb773c250e7f270dc5dad/transformed/jetified-core-splashscreen-1.2.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/26d6bad6aa8cb773c250e7f270dc5dad/transformed/jetified-core-splashscreen-1.2.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/964b1c6fe793416a649289a85b1ac6df/transformed/appcompat-1.7.1/proguard.txt
# Copyright (C) 2018 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Never inline methods, but allow shrinking and obfuscation.
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.appcompat.widget.AppCompatTextViewAutoSizeHelper$Impl* {
  <methods>;
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/964b1c6fe793416a649289a85b1ac6df/transformed/appcompat-1.7.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/ed6bfc1d395d706ec09d56837f3d6f7a/transformed/media-1.7.1/proguard.txt
# Copyright (C) 2017 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Prevent Parcelable objects from being removed or renamed.
-keep class android.support.v4.media.** implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}

# Prevent Parcelable objects from being removed or renamed.
-keep class androidx.media.** implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/ed6bfc1d395d706ec09d56837f3d6f7a/transformed/media-1.7.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/a1135f8fe94ff216b4d4a55491538e6d/transformed/recyclerview-1.4.0/proguard.txt
# Copyright (C) 2015 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# When layoutManager xml attribute is used, RecyclerView inflates
#LayoutManagers' constructors using reflection.
-keep public class * extends androidx.recyclerview.widget.RecyclerView$LayoutManager {
    public <init>(android.content.Context, android.util.AttributeSet, int, int);
    public <init>();
}

-keepclassmembers class androidx.recyclerview.widget.RecyclerView {
    public void suppressLayout(boolean);
    public boolean isLayoutSuppressed();
}
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/a1135f8fe94ff216b4d4a55491538e6d/transformed/recyclerview-1.4.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/196e5ef0f297956b5ec075992a4fa4ed/transformed/jetified-room-runtime/proguard.txt
-keep class * extends androidx.room.RoomDatabase { void <init>(); }
-dontwarn androidx.room.paging.**
-dontwarn androidx.lifecycle.LiveData

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/196e5ef0f297956b5ec075992a4fa4ed/transformed/jetified-room-runtime/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/d597888c5b8f3e19689c54ac1c975147/transformed/swiperefreshlayout-1.2.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/d597888c5b8f3e19689c54ac1c975147/transformed/swiperefreshlayout-1.2.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/99924c02877298e565719c6bfedac9a2/transformed/jetified-glide-5.0.5/proguard.txt
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
 <init>(...);
}
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}
-keep class com.bumptech.glide.load.data.ParcelFileDescriptorRewinder$InternalRewinder {
  *** rewind();
}

# Uncomment for DexGuard only
#-keepresourcexmlelements manifest/application/meta-data@value=GlideModule

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/99924c02877298e565719c6bfedac9a2/transformed/jetified-glide-5.0.5/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/7ebcefbde8de680f680180271436309c/transformed/jetified-eventbus-3.3.1/proguard.txt
-keepattributes *Annotation*
-keepclassmembers class * {
    @org.greenrobot.eventbus.Subscribe <methods>;
}
-keep enum org.greenrobot.eventbus.ThreadMode { *; }

# If using AsyncExecutord, keep required constructor of default event used.
# Adjust the class name if a custom failure event type is used.
-keepclassmembers class org.greenrobot.eventbus.util.ThrowableFailureEvent {
    <init>(java.lang.Throwable);
}

# Accessed via reflection, avoid renaming or removal
-keep class org.greenrobot.eventbus.android.AndroidComponentsImpl

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/7ebcefbde8de680f680180271436309c/transformed/jetified-eventbus-3.3.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/3b45cfe295c75ec838b4f6661ce062b9/transformed/jetified-sardine-android-0.9/proguard.txt

## SimpleXml
-dontwarn org.simpleframework.xml.stream.**
-keep class org.simpleframework.xml.**{ *; }
-keepclassmembers,allowobfuscation class * {
    @org.simpleframework.xml.* <fields>;
    @org.simpleframework.xml.* <init>(...);
}

## Sardine Android model classes: needed for XML serialization
-keep class com.thegrizzlylabs.sardineandroid.model.**{ *; }

## OkHTTP
-dontwarn okhttp3.internal.platform.ConscryptPlatform

-dontwarn org.simpleframework.xml.Element
-dontwarn org.simpleframework.xml.ElementList
-dontwarn org.simpleframework.xml.ElementListUnion
-dontwarn org.simpleframework.xml.Namespace
-dontwarn org.simpleframework.xml.Root
-dontwarn org.simpleframework.xml.convert.Converter
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/3b45cfe295c75ec838b4f6661ce062b9/transformed/jetified-sardine-android-0.9/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/ded9978a29daf0ed19a8836925803ecf/transformed/jetified-android-gif-drawable-1.2.31/proguard.txt
-keep public class pl.droidsonroids.gif.GifIOException{<init>(int, java.lang.String);}
#Prevents warnings for consumers not using AndroidX
-dontwarn androidx.annotation.**

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/ded9978a29daf0ed19a8836925803ecf/transformed/jetified-android-gif-drawable-1.2.31/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/cf3f5ee06100528d17e9b9cc923a3483/transformed/jetified-AndroidAutoSize-1.2.1/proguard.txt
# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keep class me.jessyan.autosize.** { *; }
-keep interface me.jessyan.autosize.** { *; }
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/cf3f5ee06100528d17e9b9cc923a3483/transformed/jetified-AndroidAutoSize-1.2.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/6e6884d902b13adcbfe8e039845ece54/transformed/fragment-1.6.1/proguard.txt
# Copyright (C) 2020 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# The default FragmentFactory creates Fragment instances using reflection
-if public class ** extends androidx.fragment.app.Fragment
-keepclasseswithmembers,allowobfuscation public class <1> {
    public <init>();
}

# FragmentTransition will reflectively lookup:
# androidx.transition.FragmentTransitionSupport
# We should ensure that we keep the constructor if the code using this is alive
-if class androidx.fragment.app.FragmentTransition {
   private static androidx.fragment.app.FragmentTransitionImpl resolveSupportImpl();
}
-keep class androidx.transition.FragmentTransitionSupport {
    public <init>();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/6e6884d902b13adcbfe8e039845ece54/transformed/fragment-1.6.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2a59d496ab6d2207834631e38a6e6dda/transformed/coordinatorlayout-1.1.0/proguard.txt
# Copyright (C) 2016 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# CoordinatorLayout resolves the behaviors of its child components with reflection.
-keep public class * extends androidx.coordinatorlayout.widget.CoordinatorLayout$Behavior {
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>();
}

# Make sure we keep annotations for CoordinatorLayout's DefaultBehavior and ViewPager's DecorView
-keepattributes *Annotation*

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2a59d496ab6d2207834631e38a6e6dda/transformed/coordinatorlayout-1.1.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/e3b623fd44811f3612bf2218a7f04e2f/transformed/transition-1.5.0/proguard.txt
# Copyright (C) 2017 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Keep a field in transition that is used to keep a reference to weakly-referenced object
-keepclassmembers class androidx.transition.ChangeBounds$* extends android.animation.AnimatorListenerAdapter {
  androidx.transition.ChangeBounds$ViewBounds mViewBounds;
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/e3b623fd44811f3612bf2218a7f04e2f/transformed/transition-1.5.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/c9bbc126de7bd99d98fdedc2fec182a0/transformed/dynamicanimation-1.1.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/c9bbc126de7bd99d98fdedc2fec182a0/transformed/dynamicanimation-1.1.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/faa327457170753e160c36b306ef03be/transformed/vectordrawable-animated-1.1.0/proguard.txt
# Copyright (C) 2016 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# keep setters in VectorDrawables so that animations can still work.
-keepclassmembers class androidx.vectordrawable.graphics.drawable.VectorDrawableCompat$* {
   void set*(***);
   *** get*();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/faa327457170753e160c36b306ef03be/transformed/vectordrawable-animated-1.1.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/47597c2fcaff1b4314787f0eceec66c7/transformed/jetified-savedstate-1.2.1/proguard.txt
# Copyright (C) 2019 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

-keepclassmembers,allowobfuscation class * implements androidx.savedstate.SavedStateRegistry$AutoRecreated {
    <init>();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/47597c2fcaff1b4314787f0eceec66c7/transformed/jetified-savedstate-1.2.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2e02f8d641cd2be82dd970ba0306bc8e/transformed/lifecycle-viewmodel-2.6.2/proguard.txt
-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.ViewModel {
    <init>();
}

-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application);
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/2e02f8d641cd2be82dd970ba0306bc8e/transformed/lifecycle-viewmodel-2.6.2/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/317a06fc053ba455a48b11aefcc9eef4/transformed/jetified-lifecycle-process-2.6.2/proguard.txt
# this rule is need to work properly when app is compiled with api 28, see b/142778206
-keepclassmembers class * extends androidx.lifecycle.EmptyActivityLifecycleCallbacks { *; }
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/317a06fc053ba455a48b11aefcc9eef4/transformed/jetified-lifecycle-process-2.6.2/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1e384e5eb564a059ac8b155ab95639f3/transformed/jetified-lifecycle-viewmodel-savedstate-2.6.2/proguard.txt
-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.ViewModel {
    <init>(androidx.lifecycle.SavedStateHandle);
}

-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application,androidx.lifecycle.SavedStateHandle);
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1e384e5eb564a059ac8b155ab95639f3/transformed/jetified-lifecycle-viewmodel-savedstate-2.6.2/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/5848438c4eac07523098ba74af3fbf0f/transformed/jetified-window-1.0.0/proguard.txt
# Copyright (C) 2020 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# A rule that will keep classes that implement SidecarInterface$SidecarCallback if Sidecar seems
# be used. See b/157286362 and b/165268619 for details.
# TODO(b/208543178) investigate how to pass header jar to R8 so we don't need this rule
-if class androidx.window.layout.SidecarCompat {
  public setExtensionCallback(androidx.window.layout.ExtensionInterfaceCompat$ExtensionCallbackInterface);
}
-keep class androidx.window.layout.SidecarCompat$TranslatingCallback,
 androidx.window.layout.SidecarCompat$DistinctSidecarElementCallback {
  public onDeviceStateChanged(androidx.window.sidecar.SidecarDeviceState);
  public onWindowLayoutChanged(android.os.IBinder, androidx.window.sidecar.SidecarWindowLayoutInfo);
}
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/5848438c4eac07523098ba74af3fbf0f/transformed/jetified-window-1.0.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/771a8764d9641b6cc951f010b1e77514/transformed/core-1.13.1/proguard.txt
# Never inline methods, but allow shrinking and obfuscation.
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.view.ViewCompat$Api* {
  <methods>;
}
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.view.WindowInsetsCompat$*Impl* {
  <methods>;
}
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.app.NotificationCompat$*$Api*Impl {
  <methods>;
}
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.os.UserHandleCompat$Api*Impl {
  <methods>;
}
-keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.widget.EdgeEffectCompat$Api*Impl {
  <methods>;
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/771a8764d9641b6cc951f010b1e77514/transformed/core-1.13.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/04ab81366d63e66d96dd720ac8edd15f/transformed/lifecycle-runtime-2.6.2/proguard.txt
-keepattributes AnnotationDefault,
                RuntimeVisibleAnnotations,
                RuntimeVisibleParameterAnnotations,
                RuntimeVisibleTypeAnnotations

-keepclassmembers enum androidx.lifecycle.Lifecycle$Event {
    <fields>;
}

-keep !interface * implements androidx.lifecycle.LifecycleObserver {
}

-keep class * implements androidx.lifecycle.GeneratedAdapter {
    <init>(...);
}

-keepclassmembers class ** {
    @androidx.lifecycle.OnLifecycleEvent *;
}

# this rule is need to work properly when app is compiled with api 28, see b/142778206
# Also this rule prevents registerIn from being inlined.
-keepclassmembers class androidx.lifecycle.ReportFragment$LifecycleCallbacks { *; }
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/04ab81366d63e66d96dd720ac8edd15f/transformed/lifecycle-runtime-2.6.2/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/aa6376e06bc2402f5c2ec54d781e95dc/transformed/jetified-okhttp-release/proguard.txt
# JSR 305 annotations are for embedding nullability information.
-dontwarn javax.annotation.**

# Animal Sniffer compileOnly dependency to ensure APIs are compatible with older versions of Java.
-dontwarn org.codehaus.mojo.animal_sniffer.*

# OkHttp platform used only on JVM and when Conscrypt and other security providers are available.
# May be used with robolectric or deliberate use of Bouncy Castle on Android
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/aa6376e06bc2402f5c2ec54d781e95dc/transformed/jetified-okhttp-release/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/431afbc1184d9388b6ca01620b293948/transformed/jetified-startup-runtime-1.2.0/proguard.txt
# It's important that we preserve initializer names, given they are used in the AndroidManifest.xml.
-keepnames class * extends androidx.startup.Initializer

# These Proguard rules ensures that ComponentInitializers are are neither shrunk nor obfuscated,
# and are a part of the primary dex file. This is because they are discovered and instantiated
# during application startup.
-keep class * extends androidx.startup.Initializer {
    # Keep the public no-argument constructor while allowing other methods to be optimized.
    <init>();
}

-assumenosideeffects class androidx.startup.StartupLogger { public static <methods>; }

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/431afbc1184d9388b6ca01620b293948/transformed/jetified-startup-runtime-1.2.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/39f9cd4d689750470ff24ad803acc050/transformed/versionedparcelable-1.1.1/proguard.txt
-keep class * implements androidx.versionedparcelable.VersionedParcelable
-keep public class android.support.**Parcelizer { *; }
-keep public class androidx.**Parcelizer { *; }
-keep public class androidx.versionedparcelable.ParcelImpl

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/39f9cd4d689750470ff24ad803acc050/transformed/versionedparcelable-1.1.1/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/c9192e11621423a582ef5a651c1439df/transformed/shrink-rules/lib/META-INF/proguard/androidx-collection-collection-ktx.pro
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/c9192e11621423a582ef5a651c1439df/transformed/shrink-rules/lib/META-INF/proguard/androidx-collection-collection-ktx.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1f523c6648610335c03d245c60602de2/transformed/jetified-sqlite-framework/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/1f523c6648610335c03d245c60602de2/transformed/jetified-sqlite-framework/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/78b733d6a3219aac71e416ee9e2cd44a/transformed/jetified-sqlite/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/78b733d6a3219aac71e416ee9e2cd44a/transformed/jetified-sqlite/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/f55d1ec8c768c69e9d7bcbd5b684ccaa/transformed/shrink-rules/lib/META-INF/proguard/gson.pro
### Gson ProGuard and R8 rules which are relevant for all users
### This file is automatically recognized by ProGuard and R8, see https://developer.android.com/build/shrink-code#configuration-files
###
### IMPORTANT:
### - These rules are additive; don't include anything here which is not specific to Gson (such as completely
###   disabling obfuscation for all classes); the user would be unable to disable that then
### - These rules are not complete; users will most likely have to add additional rules for their specific
###   classes, for example to disable obfuscation for certain fields or to keep no-args constructors
###

# Keep generic signatures; needed for correct type resolution
-keepattributes Signature

# Keep Gson annotations
# Note: Cannot perform finer selection here to only cover Gson annotations, see also https://stackoverflow.com/q/47515093
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

### The following rules are needed for R8 in "full mode" which only adheres to `-keepattribtues` if
### the corresponding class or field is matches by a `-keep` rule as well, see
### https://r8.googlesource.com/r8/+/refs/heads/main/compatibility-faq.md#r8-full-mode

# Keep class TypeToken (respectively its generic signature) if present
-if class com.google.gson.reflect.TypeToken
-keep,allowobfuscation class com.google.gson.reflect.TypeToken

# Keep any (anonymous) classes extending TypeToken
-keep,allowobfuscation class * extends com.google.gson.reflect.TypeToken

# Keep classes with @JsonAdapter annotation
-keep,allowobfuscation,allowoptimization @com.google.gson.annotations.JsonAdapter class *

# Keep fields with any other Gson annotation
# Also allow obfuscation, assuming that users will additionally use @SerializedName or
# other means to preserve the field names
-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.Expose <fields>;
  @com.google.gson.annotations.JsonAdapter <fields>;
  @com.google.gson.annotations.Since <fields>;
  @com.google.gson.annotations.Until <fields>;
}

# Keep no-args constructor of classes which can be used with @JsonAdapter
# By default their no-args constructor is invoked to create an adapter instance
-keepclassmembers class * extends com.google.gson.TypeAdapter {
  <init>();
}
-keepclassmembers class * implements com.google.gson.TypeAdapterFactory {
  <init>();
}
-keepclassmembers class * implements com.google.gson.JsonSerializer {
  <init>();
}
-keepclassmembers class * implements com.google.gson.JsonDeserializer {
  <init>();
}

# Keep fields annotated with @SerializedName for classes which are referenced.
# If classes with fields annotated with @SerializedName have a no-args
# constructor keep that as well. Based on
# https://issuetracker.google.com/issues/150189783#comment11.
# See also https://github.com/google/gson/pull/2420#discussion_r1241813541
# for a more detailed explanation.
-if class *
-keepclasseswithmembers,allowobfuscation class <1> {
  @com.google.gson.annotations.SerializedName <fields>;
}
-if class * {
  @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers,allowobfuscation,allowoptimization class <1> {
  <init>();
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/f55d1ec8c768c69e9d7bcbd5b684ccaa/transformed/shrink-rules/lib/META-INF/proguard/gson.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9dce11521b8612445740cc5ad8de81ef/transformed/jetified-wrapper-android-3.2.3/proguard.txt
-keepclasseswithmembers class * {
    native <methods>;
}
-keep class com.whl.quickjs.**{*;}
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9dce11521b8612445740cc5ad8de81ef/transformed/jetified-wrapper-android-3.2.3/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9acfe5934575a0928784b7307aa40e6d/transformed/shrink-rules/lib/META-INF/proguard/androidx-annotations.pro
-keep,allowobfuscation @interface androidx.annotation.Keep
-keep @androidx.annotation.Keep class * {*;}

-keepclasseswithmembers class * {
    @androidx.annotation.Keep <methods>;
}

-keepclasseswithmembers class * {
    @androidx.annotation.Keep <fields>;
}

-keepclasseswithmembers class * {
    @androidx.annotation.Keep <init>(...);
}

-keepclassmembers,allowobfuscation class * {
  @androidx.annotation.DoNotInline <methods>;
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9acfe5934575a0928784b7307aa40e6d/transformed/shrink-rules/lib/META-INF/proguard/androidx-annotations.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/e99a9d11e9f2164fd16bf62c9c2cf2ab/transformed/jetified-annotation-experimental-1.5.0/proguard.txt
# Intentionally empty proguard rules to indicate this library is safe to shrink

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/e99a9d11e9f2164fd16bf62c9c2cf2ab/transformed/jetified-annotation-experimental-1.5.0/proguard.txt
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/d4a1dd1081c441636db1e7ff01700892/transformed/shrink-rules/lib/META-INF/com.android.tools/r8/coroutines.pro
# When editing this file, update the following files as well:
# - META-INF/proguard/coroutines.pro
# - META-INF/com.android.tools/proguard/coroutines.pro

# Most of volatile fields are updated with AFU and should not be mangled
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# Same story for the standard library's SafeContinuation that also uses AtomicReferenceFieldUpdater
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}

# These classes are only required by kotlinx.coroutines.debug.AgentPremain, which is only loaded when
# kotlinx-coroutines-core is used as a Java agent, so these are not needed in contexts where ProGuard is used.
-dontwarn java.lang.instrument.ClassFileTransformer
-dontwarn sun.misc.SignalHandler
-dontwarn java.lang.instrument.Instrumentation
-dontwarn sun.misc.Signal

# Only used in `kotlinx.coroutines.internal.ExceptionsConstructor`.
# The case when it is not available is hidden in a `try`-`catch`, as well as a check for Android.
-dontwarn java.lang.ClassValue

# An annotation used for build tooling, won't be directly accessed.
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/d4a1dd1081c441636db1e7ff01700892/transformed/shrink-rules/lib/META-INF/com.android.tools/r8/coroutines.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/673ecd04004dd1620ec2c944462c6a66/transformed/shrink-rules/lib/META-INF/com.android.tools/r8-from-1.6.0/coroutines.pro
# Allow R8 to optimize away the FastServiceLoader.
# Together with ServiceLoader optimization in R8
# this results in direct instantiation when loading Dispatchers.Main
-assumenosideeffects class kotlinx.coroutines.internal.MainDispatcherLoader {
    boolean FAST_SERVICE_LOADER_ENABLED return false;
}

-assumenosideeffects class kotlinx.coroutines.internal.FastServiceLoaderKt {
    boolean ANDROID_DETECTED return true;
}

# Disable support for "Missing Main Dispatcher", since we always have Android main dispatcher
-assumenosideeffects class kotlinx.coroutines.internal.MainDispatchersKt {
    boolean SUPPORT_MISSING return false;
}

# Statically turn off all debugging facilities and assertions
-assumenosideeffects class kotlinx.coroutines.DebugKt {
    boolean getASSERTIONS_ENABLED() return false;
    boolean getDEBUG() return false;
    boolean getRECOVER_STACK_TRACES() return false;
}

# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/673ecd04004dd1620ec2c944462c6a66/transformed/shrink-rules/lib/META-INF/com.android.tools/r8-from-1.6.0/coroutines.pro
# The proguard configuration file for the following section is /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9bf41e8ade90790d7eb8d8c19517b7fb/transformed/jetified-avif-1.1.1.14d8e3c4/proguard.txt
# Proguard rules for the JNI Bindings.
# For explanation, see:
# https://www.guardsquare.com/manual/configuration/examples#native

# Keep the names of the native methods unobfuscated.
-keepclasseswithmembernames,includedescriptorclasses class * {
  native <methods>;
}

# Members of these classes may be accessed from native methods. Keep them
# unobfuscated.
-keep class org.aomedia.avif.android.AvifDecoder {
  *;
}
-keep class org.aomedia.avif.android.AvifDecoder$Info {
  *;
}


# End of content from /home/hatch/workspace/tools/gradle-home8/caches/8.14.3/transforms/9bf41e8ade90790d7eb8d8c19517b7fb/transformed/jetified-avif-1.1.1.14d8e3c4/proguard.txt
# The proguard configuration file for the following section is <unknown>

# End of content from <unknown>-keep class com.fongmi.android.tv.api.loader.** { *; }
-keep class com.fongmi.chaquo.** { *; }
-keep class com.chaquo.python.** { *; }
-keep class com.fongmi.quickjs.** { *; }
-keep class com.whl.quickjs.** { *; }
-keep class com.android.cast.** { *; }
-dontwarn **
-dontobfuscate
-dontoptimize
-dontwarn **
-keep class androidx.startup.** { *; }
-keep class androidx.emoji2.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.profileinstaller.** { *; }
-keep class androidx.customview.poolingcontainer.** { *; }
-keep class com.getkeepsafe.relinker.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class com.whl.quickjs.** { *; }
-keep class org.aomedia.avif.** { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep class androidx.core.view.ViewKt { *; }
-keep class androidx.core.view.ViewGroupKt { *; }
-keep class androidx.core.graphics.PaintCompat { *; }
-keep class com.fongmi.android.tv.Startup { *; }
-keep class okhttp3.internal.platform.PlatformInitializer { *; }
-keep class * extends androidx.startup.Initializer { *; }
-keep class com.fongmi.** { *; }
-keep class com.github.catvod.** { *; }
-keep class org.greenrobot.eventbus.** { *; }
-keepattributes *Annotation*
-keepclassmembers class * { @org.greenrobot.eventbus.Subscribe <methods>; }
-keepclassmembers class * { @com.google.gson.annotations.SerializedName <fields>; }
-keep class com.google.gson.** { *; }
-dontwarn **

-keep class com.hg.tvmovie.** { *; }
