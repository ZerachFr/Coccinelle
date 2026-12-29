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
    @Test fun sameAnnularTapAndDwellAtBothLevelsWithCancellation(){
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
        fun pointer(action:Int,point:Pair<Float,Float>,down:Long,expectHandled:Boolean=true){
            instrument.runOnMainSync {
                val origin=IntArray(2);active.window.decorView.getLocationOnScreen(origin)
                val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point.first,point.second,0)
                event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                event.offsetLocation(-origin[0].toFloat(),-origin[1].toFloat())
                val handled=active.dispatchTouchEvent(event)
                if(expectHandled)assertTrue("Real touch hierarchy consumed action $action at $point",handled)
                event.recycle()
            }
        }
        fun tap(point:Pair<Float,Float>){
            val down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,point,down);pointer(MotionEvent.ACTION_UP,point,down)
        }
        fun capture(scenario:ActivityScenario<DriveWheelActivity>,name:String){
            var bytes:ByteArray?=null
            scenario.onActivity{bytes=preview(it.findViewById<View>(android.R.id.content))}
            bytes?.let{savePreview(name,it)}
        }
        fun assertCategory(tag:String){
            instrument.runOnMainSync{assertNotNull(active.findViewById<View>(android.R.id.content).findViewWithTag<View>(tag))}
        }
        try{
            ActivityScenario.launch<DriveWheelActivity>(Intent(context,DriveWheelActivity::class.java)).use{scenario->
                scenario.onActivity{active=it}
                val start=awaitCenter(scenario,"drive_center_handle");val gps=awaitCenter(scenario,"drive_sector_gps");val vehicle=awaitCenter(scenario,"drive_sector_vehicles")
                capture(scenario,"coccinelle-v126-annulus")
                // Switch and re-center before dwell; no category selection.
                var down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,start,down);pointer(MotionEvent.ACTION_MOVE,gps,down);SystemClock.sleep(150)
                // ActivityScenario.onActivity waits for idleness; a continuously scheduled
                // progress animation would finish the 700 ms dwell before the capture returns.
                var progressBytes:ByteArray?=null
                instrument.runOnMainSync { progressBytes=preview(active.findViewById<View>(android.R.id.content)) }
                pointer(MotionEvent.ACTION_MOVE,vehicle,down);SystemClock.sleep(250)
                assertCategory("drive_sector_gps")
                pointer(MotionEvent.ACTION_MOVE,start,down);SystemClock.sleep(800)
                assertCategory("drive_sector_gps")
                pointer(MotionEvent.ACTION_CANCEL,start,down)
                progressBytes?.let{savePreview("coccinelle-v126-progress",it)}
                // Tap near the outside edge of the GPS wedge, beyond its rectangular icon/label.
                var edge= gps
                scenario.onActivity{activity->
                    val layer=activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_annulus")
                    val d=activity.resources.displayMetrics.density
                    val radius=minOf(layer.width,layer.height)/2f-10*d
                    edge=start.first to (start.second-radius)
                }
                tap(edge)
                awaitCenter(scenario,"drive_app_maps");assertTrue(launched.isEmpty())
                capture(scenario,"coccinelle-v126-submenu")
                // Center short-tap = back; same visual/gesture contract after entering category.
                tap(awaitCenter(scenario,"drive_center_handle"));awaitCenter(scenario,"drive_sector_gps")
                val start2=awaitCenter(scenario,"drive_center_handle");val gps2=awaitCenter(scenario,"drive_sector_gps")
                down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,start2,down);pointer(MotionEvent.ACTION_MOVE,gps2,down)
                SystemClock.sleep(850);awaitCenter(scenario,"drive_app_maps")
                // Releasing the old gesture after category transition cannot start an app.
                pointer(MotionEvent.ACTION_UP,gps2,down,false);assertTrue(launched.isEmpty())
                val submenu=awaitCenter(scenario,"drive_center_handle");val maps=awaitCenter(scenario,"drive_app_maps")
                down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,submenu,down);pointer(MotionEvent.ACTION_MOVE,maps,down);SystemClock.sleep(230)
                pointer(MotionEvent.ACTION_MOVE,submenu,down);SystemClock.sleep(800);assertTrue(launched.isEmpty())
                pointer(MotionEvent.ACTION_CANCEL,submenu,down)
                down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,submenu,down);pointer(MotionEvent.ACTION_MOVE,maps,down);SystemClock.sleep(850)
                instrument.waitForIdleSync();assertEquals(listOf("maps"),launched)
            }
            ActivityScenario.launch<DriveWheelActivity>(Intent(context,DriveWheelActivity::class.java).putExtra(DriveWheelActivity.EXTRA_SECTOR,"gps")).use{scenario->
                scenario.onActivity{active=it}
                tap(awaitCenter(scenario,"drive_app_waze"));instrument.waitForIdleSync();assertEquals(listOf("maps","waze"),launched)
            }
        }finally{DriveWheelTestHooks.resolve=null;DriveWheelTestHooks.launch=null}
    }
}
