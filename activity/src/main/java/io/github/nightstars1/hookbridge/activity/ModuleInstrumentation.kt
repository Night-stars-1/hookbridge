package io.github.nightstars1.hookbridge.activity

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PersistableBundle
import android.os.TestLooperManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * 包装宿主原始 [Instrumentation]，所有调用原样转发，只额外处理：
 * - [newActivity]：宿主 ClassLoader 找不到模块 Activity 时，用模块 ClassLoader 创建；
 * - [callActivityOnCreate]：模块 Activity 注入模块资源并修正状态 Bundle 的 ClassLoader，
 *   之后派发 [ModuleActivities.Config.beforeActivityCreate]。
 */
internal class ModuleInstrumentation(private val baseInstance: Instrumentation) : Instrumentation() {

    private fun Activity.beforeCreate(icicle: Bundle?) {
        if (ModuleActivities.isModuleActivity(this)) {
            icicle?.classLoader = ModuleActivities.moduleClassLoader
            ModuleActivities.injectResources(resources)
        }
        val callback = ModuleActivities.config?.beforeActivityCreate ?: return
        runCatching { callback(this) }.onFailure { Log.e(ModuleActivities.TAG, "beforeActivityCreate 回调失败", it) }
    }

    override fun newActivity(cl: ClassLoader?, className: String?, intent: Intent?): Activity? = try {
        baseInstance.newActivity(cl, className, intent)
    } catch (e: Throwable) {
        val moduleClass = className?.let(ModuleActivities::moduleActivityClass) ?: throw e
        moduleClass.getDeclaredConstructor().newInstance() as Activity
    }

    override fun onCreate(arguments: Bundle?) {
        baseInstance.onCreate(arguments)
    }

    override fun start() {
        baseInstance.start()
    }

    override fun onStart() {
        baseInstance.onStart()
    }

    override fun onException(obj: Any?, e: Throwable?) = baseInstance.onException(obj, e)

    override fun sendStatus(resultCode: Int, results: Bundle?) {
        baseInstance.sendStatus(resultCode, results)
    }

    override fun addResults(results: Bundle?) {
        baseInstance.addResults(results)
    }

    override fun finish(resultCode: Int, results: Bundle?) {
        baseInstance.finish(resultCode, results)
    }

    override fun setAutomaticPerformanceSnapshots() {
        baseInstance.setAutomaticPerformanceSnapshots()
    }

    override fun startPerformanceSnapshot() {
        baseInstance.startPerformanceSnapshot()
    }

    override fun endPerformanceSnapshot() {
        baseInstance.endPerformanceSnapshot()
    }

    override fun onDestroy() {
        baseInstance.onDestroy()
    }

    override fun getContext(): Context? = baseInstance.context

    override fun getComponentName(): ComponentName? = baseInstance.componentName

    override fun getTargetContext(): Context? = baseInstance.targetContext

    override fun getProcessName(): String? =
        baseInstance.processName

    override fun isProfiling() = baseInstance.isProfiling

    override fun startProfiling() {
        baseInstance.startProfiling()
    }

    override fun stopProfiling() {
        baseInstance.stopProfiling()
    }

    override fun setInTouchMode(inTouch: Boolean) {
        baseInstance.setInTouchMode(inTouch)
    }

    override fun waitForIdle(recipient: Runnable?) {
        baseInstance.waitForIdle(recipient)
    }

    override fun waitForIdleSync() {
        baseInstance.waitForIdleSync()
    }

    override fun runOnMainSync(runner: Runnable?) {
        baseInstance.runOnMainSync(runner)
    }

    override fun startActivitySync(intent: Intent?): Activity? = baseInstance.startActivitySync(intent)

    override fun startActivitySync(intent: Intent, options: Bundle?): Activity =
        if (Build.VERSION.SDK_INT >= 28) baseInstance.startActivitySync(intent, options) else error("Operating system not supported")

    override fun addMonitor(monitor: ActivityMonitor?) {
        baseInstance.addMonitor(monitor)
    }

    override fun addMonitor(cls: String?, result: ActivityResult?, block: Boolean): ActivityMonitor? =
        baseInstance.addMonitor(cls, result, block)

    override fun addMonitor(filter: IntentFilter?, result: ActivityResult?, block: Boolean): ActivityMonitor? =
        baseInstance.addMonitor(filter, result, block)

    override fun checkMonitorHit(monitor: ActivityMonitor?, minHits: Int) = baseInstance.checkMonitorHit(monitor, minHits)

    override fun waitForMonitor(monitor: ActivityMonitor?): Activity? = baseInstance.waitForMonitor(monitor)

    override fun waitForMonitorWithTimeout(monitor: ActivityMonitor?, timeOut: Long): Activity? =
        baseInstance.waitForMonitorWithTimeout(monitor, timeOut)

    override fun removeMonitor(monitor: ActivityMonitor?) {
        baseInstance.removeMonitor(monitor)
    }

    override fun invokeContextMenuAction(targetActivity: Activity?, id: Int, flag: Int) =
        baseInstance.invokeContextMenuAction(targetActivity, id, flag)

    override fun invokeMenuActionSync(targetActivity: Activity?, id: Int, flag: Int) =
        baseInstance.invokeMenuActionSync(targetActivity, id, flag)

    override fun sendCharacterSync(keyCode: Int) {
        baseInstance.sendCharacterSync(keyCode)
    }

    override fun sendKeyDownUpSync(key: Int) {
        baseInstance.sendKeyDownUpSync(key)
    }

    override fun sendKeySync(event: KeyEvent?) {
        baseInstance.sendKeySync(event)
    }

    override fun sendPointerSync(event: MotionEvent?) {
        baseInstance.sendPointerSync(event)
    }

    override fun sendStringSync(text: String?) {
        baseInstance.sendStringSync(text)
    }

    override fun sendTrackballEventSync(event: MotionEvent?) {
        baseInstance.sendTrackballEventSync(event)
    }

    override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application? =
        baseInstance.newApplication(cl, className, context)

    override fun callApplicationOnCreate(app: Application?) {
        baseInstance.callApplicationOnCreate(app)
    }

    override fun newActivity(
        clazz: Class<*>?, context: Context?,
        token: IBinder?, application: Application?,
        intent: Intent?, info: ActivityInfo?,
        title: CharSequence?, parent: Activity?,
        id: String?, lastNonConfigurationInstance: Any?
    ): Activity? = baseInstance.newActivity(
        clazz, context,
        token, application,
        intent, info, title,
        parent, id, lastNonConfigurationInstance
    )

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?, persistentState: PersistableBundle?) {
        activity.beforeCreate(icicle)
        baseInstance.callActivityOnCreate(activity, icicle, persistentState)
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        activity.beforeCreate(icicle)
        baseInstance.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnDestroy(activity: Activity?) {
        baseInstance.callActivityOnDestroy(activity)
    }

    override fun callActivityOnRestoreInstanceState(activity: Activity, savedInstanceState: Bundle) {
        baseInstance.callActivityOnRestoreInstanceState(activity, savedInstanceState)
    }

    override fun callActivityOnRestoreInstanceState(activity: Activity, savedInstanceState: Bundle?, persistentState: PersistableBundle?) {
        baseInstance.callActivityOnRestoreInstanceState(activity, savedInstanceState, persistentState)
    }

    override fun callActivityOnPostCreate(activity: Activity, savedInstanceState: Bundle?) {
        baseInstance.callActivityOnPostCreate(activity, savedInstanceState)
    }

    override fun callActivityOnPostCreate(activity: Activity, savedInstanceState: Bundle?, persistentState: PersistableBundle?) {
        baseInstance.callActivityOnPostCreate(activity, savedInstanceState, persistentState)
    }

    override fun callActivityOnNewIntent(activity: Activity?, intent: Intent?) {
        baseInstance.callActivityOnNewIntent(activity, intent)
    }

    override fun callActivityOnStart(activity: Activity?) {
        baseInstance.callActivityOnStart(activity)
    }

    override fun callActivityOnRestart(activity: Activity?) {
        baseInstance.callActivityOnRestart(activity)
    }

    override fun callActivityOnPause(activity: Activity?) {
        baseInstance.callActivityOnPause(activity)
    }

    override fun callActivityOnResume(activity: Activity?) {
        baseInstance.callActivityOnResume(activity)
    }

    override fun callActivityOnStop(activity: Activity?) {
        baseInstance.callActivityOnStop(activity)
    }

    override fun callActivityOnUserLeaving(activity: Activity?) {
        baseInstance.callActivityOnUserLeaving(activity)
    }

    override fun callActivityOnSaveInstanceState(activity: Activity, outState: Bundle) {
        baseInstance.callActivityOnSaveInstanceState(activity, outState)
    }

    override fun callActivityOnSaveInstanceState(activity: Activity, outState: Bundle, outPersistentState: PersistableBundle) {
        baseInstance.callActivityOnSaveInstanceState(activity, outState, outPersistentState)
    }

    override fun callActivityOnPictureInPictureRequested(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 30) baseInstance.callActivityOnPictureInPictureRequested(activity)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun startAllocCounting() {
        baseInstance.startAllocCounting()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun stopAllocCounting() {
        baseInstance.stopAllocCounting()
    }

    override fun getAllocCounts(): Bundle? = baseInstance.allocCounts

    override fun getBinderCounts(): Bundle? = baseInstance.binderCounts

    override fun getUiAutomation(): UiAutomation? = baseInstance.uiAutomation

    override fun getUiAutomation(flags: Int): UiAutomation? =
        baseInstance.getUiAutomation(flags)

    override fun acquireLooperManager(looper: Looper?): TestLooperManager? =
        baseInstance.acquireLooperManager(looper)
}