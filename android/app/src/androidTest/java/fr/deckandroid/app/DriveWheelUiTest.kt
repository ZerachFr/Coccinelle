package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class DriveWheelUiTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private fun savePreview(name:String,bytes:ByteArray){
        // Synthetic fixture only. Keep a log fallback because some hosted emulators
        // discard /data/local/tmp files when the instrumentation process ends.
        val encoded=android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
        val chunks=encoded.chunked(1800)
        chunks.forEachIndexed{i,chunk->android.util.Log.i("DriveWheelPreview","$name ${i+1}/${chunks.size} $chunk")}
        // No shell output dependency: the CI test report retains these log chunks.
    }
    private fun preview(view:View):ByteArray {
        val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val scale=minOf(1f,480f/view.width)
        val resized=if(scale<1f)Bitmap.createScaledBitmap(bitmap,(view.width*scale).toInt(),(view.height*scale).toInt(),true)else bitmap
        val out=ByteArrayOutputStream();resized.compress(Bitmap.CompressFormat.JPEG,78,out)
        if(resized!==bitmap)resized.recycle();bitmap.recycle();return out.toByteArray()
    }
    @Test fun registeredWidgetInflatesAndOpensRealCategoryActivity() {
        val providers=AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName,android.os.Process.myUserHandle())
        val provider=providers.first{it.provider.className==DriveWheelWidgetReceiver::class.java.name}
        assertEquals(4,provider.targetCellWidth);assertEquals(3,provider.targetCellHeight)
        assertEquals(R.layout.drive_wheel_widget,provider.initialLayout)
        @Suppress("DEPRECATION")
        val info=context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().none{it in setOf("android.permission.QUERY_ALL_PACKAGES","android.permission.ACCESS_FINE_LOCATION","android.permission.ACCESS_COARSE_LOCATION","android.permission.BIND_NOTIFICATION_LISTENER_SERVICE","android.permission.BIND_ACCESSIBILITY_SERVICE")})
        val monitor=instrument.addMonitor(DriveWheelActivity::class.java.name,null,false)
        try{
            var capture:ByteArray?=null
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity{activity->
                    val root=DriveWheelWidget.views(context,125).apply(activity,FrameLayout(activity))
                    val ids=listOf(R.id.drive_gps,R.id.drive_vehicles,R.id.drive_parking,R.id.drive_find,R.id.drive_networks,R.id.drive_services,R.id.drive_widget_center)
                    assertTrue(ids.all{root.findViewById<View>(it).isClickable})
                    val density=context.resources.displayMetrics.density
                    val width=(290*density).toInt();val height=(190*density).toInt()
                    root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    root.layout(0,0,width,height)
                    assertTrue(ids.all{root.findViewById<View>(it).height>0})
                    capture=preview(root)
                    assertTrue(root.findViewById<View>(R.id.drive_networks).performClick())
                }
                val opened=monitor.waitForActivityWithTimeout(10000) as? DriveWheelActivity
                assertNotNull(opened)
                instrument.waitForIdleSync()
                instrument.runOnMainSync{
                    assertEquals("networks",opened!!.intent.getStringExtra(DriveWheelActivity.EXTRA_SECTOR))
                    assertNotNull(opened.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_app_electra"))
                    opened.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_next").performClick()
                    assertNotNull(opened.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_app_zunder"))
                    opened.finish()
                }
            }
            capture?.let{savePreview("coccinelle-drive-widget",it)}
        }finally{instrument.removeMonitor(monitor)}
    }
    @Test fun directNavigationEntryAndAccessibleTapWithoutLaunchingMissingApp(){
        val monitor=instrument.addMonitor(DriveWheelActivity::class.java.name,null,false)
        DriveWheelTestHooks.resolve={null}
        try{
            ActivityScenario.launch(MainActivity::class.java).use{
                compose.onNodeWithTag("mode-navigation").performClick()
                compose.onNodeWithTag("open-drive-wheel").performClick()
                val opened=monitor.waitForActivityWithTimeout(10000) as? DriveWheelActivity
                assertNotNull(opened);instrument.waitForIdleSync()
                instrument.runOnMainSync{
                    val root=opened!!.findViewById<View>(android.R.id.content)
                    assertTrue(root.findViewWithTag<View>("drive_sector_vehicles").performClick())
                    val button=root.findViewWithTag<View>("drive_app_kia")
                    assertTrue(button.contentDescription.toString().contains("non disponible"))
                    assertTrue(button.performClick()) // missing app prompts association instead of launching
                }
                instrument.waitForIdleSync()
                assertFalse(opened!!.isFinishing)
                instrument.runOnMainSync{opened.finish()}
            }
        }finally{DriveWheelTestHooks.resolve=null;instrument.removeMonitor(monitor)}
    }
    @Test fun holdGlideReleaseAndCancelAreExplicit(){
        val launched=mutableListOf<String>()
        DriveWheelTestHooks.resolve={entry->DriveLaunchTarget(ComponentName("test.synthetic",entry.id),entry.label)}
        DriveWheelTestHooks.launch={target->launched.add(target.component.className);true}
        fun awaitCenter(scenario:ActivityScenario<DriveWheelActivity>,tag:String):Pair<Float,Float>{
            repeat(80){
                var point:Pair<Float,Float>?=null
                scenario.onActivity{activity->
                    val view=activity.findViewById<View>(android.R.id.content).findViewWithTag<View>(tag)
                    val rect=android.graphics.Rect()
                    if(view!=null&&view.isLaidOut&&view.width>0&&view.height>0&&view.getGlobalVisibleRect(rect)&&rect.width()>0&&rect.height()>0){
                        val xy=IntArray(2);view.getLocationOnScreen(xy);point=xy[0]+view.width/2f to xy[1]+view.height/2f
                    }
                }
                point?.let{return it}
                SystemClock.sleep(50)
            }
            throw AssertionError("Wheel target $tag was not laid out and visible")
        }
        lateinit var active:DriveWheelActivity
        fun pointer(scenario:ActivityScenario<DriveWheelActivity>,action:Int,point:Pair<Float,Float>,down:Long){
            // Exercise the real Activity view hierarchy and OnTouchListener. The emulator's
            // floating taskbar can otherwise intercept Instrumentation's system-wide injection.
            instrument.runOnMainSync {
                val activity=active
                val origin=IntArray(2);activity.window.decorView.getLocationOnScreen(origin)
                val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point.first,point.second,0)
                event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                event.offsetLocation(-origin[0].toFloat(),-origin[1].toFloat())
                assertTrue("Real touch hierarchy consumed action $action at $point",activity.dispatchTouchEvent(event))
                event.recycle()
            }
        }
        try{
            ActivityScenario.launch<DriveWheelActivity>(Intent(context,DriveWheelActivity::class.java)).use{scenario->
                scenario.onActivity{active=it}
                val start=awaitCenter(scenario,"drive_center_handle");val gps=awaitCenter(scenario,"drive_sector_gps");val vehicle=awaitCenter(scenario,"drive_sector_vehicles");var screenshot:ByteArray?=null
                scenario.onActivity{activity->screenshot=preview(activity.findViewById<View>(android.R.id.content))}
                screenshot?.let{savePreview("coccinelle-drive-wheel",it)}
                var down=SystemClock.uptimeMillis();pointer(scenario,MotionEvent.ACTION_DOWN,start,down);pointer(scenario,MotionEvent.ACTION_MOVE,gps,down);SystemClock.sleep(850)
                var progressPreview:ByteArray?=null
                instrument.runOnMainSync{assertNull(active.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_drag_overlay"));progressPreview=preview(active.findViewById<View>(android.R.id.content))}
                pointer(scenario,MotionEvent.ACTION_MOVE,vehicle,down);SystemClock.sleep(1250)
                instrument.runOnMainSync{assertNull(active.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_drag_overlay"))}
                pointer(scenario,MotionEvent.ACTION_MOVE,start,down);progressPreview?.let{savePreview("coccinelle-drive-progress",it)};SystemClock.sleep(2150)
                instrument.runOnMainSync{assertNull(active.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_drag_overlay"))}
                pointer(scenario,MotionEvent.ACTION_MOVE,gps,down);SystemClock.sleep(2150)
                instrument.waitForIdleSync()
                awaitCenter(scenario,"drive_drag_choice_maps")
                var radialPreview:ByteArray?=null
                scenario.onActivity{activity->radialPreview=preview(activity.findViewById<View>(android.R.id.content))}
                radialPreview?.let{savePreview("coccinelle-drive-radial",it)}
                pointer(scenario,MotionEvent.ACTION_CANCEL,start,down);instrument.waitForIdleSync()
                assertTrue(launched.isEmpty())
                down=SystemClock.uptimeMillis();pointer(scenario,MotionEvent.ACTION_DOWN,start,down);pointer(scenario,MotionEvent.ACTION_MOVE,gps,down);SystemClock.sleep(2150)
                awaitCenter(scenario,"drive_drag_choice_maps");pointer(scenario,MotionEvent.ACTION_UP,gps,down)
                awaitCenter(scenario,"drive_app_waze");assertTrue(launched.isEmpty())
                scenario.onActivity{activity->activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_back").performClick()}
                awaitCenter(scenario,"drive_center_handle")
                down=SystemClock.uptimeMillis();pointer(scenario,MotionEvent.ACTION_DOWN,start,down);pointer(scenario,MotionEvent.ACTION_MOVE,gps,down);SystemClock.sleep(2150)
                instrument.waitForIdleSync()
                val target=awaitCenter(scenario,"drive_drag_choice_maps")
                pointer(scenario,MotionEvent.ACTION_MOVE,target,down);pointer(scenario,MotionEvent.ACTION_UP,target,down);instrument.waitForIdleSync()
                assertEquals(listOf("maps"),launched)
            }
        }finally{DriveWheelTestHooks.resolve=null;DriveWheelTestHooks.launch=null}
    }
}
