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
import kotlin.math.roundToInt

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
        assertEquals(3,provider.targetCellWidth);assertEquals(3,provider.targetCellHeight)
        assertEquals(R.layout.drive_wheel_widget,provider.initialLayout)
        @Suppress("DEPRECATION")
        val info=context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().none{it in setOf("android.permission.QUERY_ALL_PACKAGES","android.permission.ACCESS_FINE_LOCATION","android.permission.ACCESS_COARSE_LOCATION","android.permission.BIND_NOTIFICATION_LISTENER_SERVICE","android.permission.BIND_ACCESSIBILITY_SERVICE")})
        val monitor=instrument.addMonitor(DriveWheelActivity::class.java.name,null,false)
        try{
            var capture:ByteArray?=null
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity{activity->
                    val root=DriveWheelWidget.viewsForSize(context,125,290f,190f).apply(activity,FrameLayout(activity))
                    val ids=listOf(R.id.drive_gps,R.id.drive_vehicles,R.id.drive_parking,R.id.drive_find,R.id.drive_networks,R.id.drive_services,R.id.drive_widget_center)
                    assertTrue(ids.all{root.findViewById<View>(it).isClickable})
                    val density=context.resources.displayMetrics.density
                    val width=(290*density).toInt();val height=(190*density).toInt()
                    root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    root.layout(0,0,width,height)
                    assertTrue(ids.all{root.findViewById<View>(it).height>0})
                    val wheel=root.findViewById<View>(R.id.drive_widget_disc)
                    assertEquals(wheel.width,wheel.height)
                    if(android.os.Build.VERSION.SDK_INT>=31)assertTrue(kotlin.math.abs((186*density).toInt()-wheel.width)<=1)
                    capture=preview(root)
                    assertTrue(root.findViewById<View>(R.id.drive_networks).performClick())
                }
                val opened=monitor.waitForActivityWithTimeout(10000) as? DriveWheelActivity
                assertNotNull(opened)
                instrument.waitForIdleSync()
                instrument.runOnMainSync{
                    assertEquals("networks",opened!!.intent.getStringExtra(DriveWheelActivity.EXTRA_SECTOR))
                    assertNotNull(opened.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_app_electra"))
                    val root=opened.findViewById<View>(android.R.id.content)
                    assertNull(root.findViewWithTag<View>("drive_next"))
                    val entries=DriveWheelCatalog.entries.filter{it.sector==DriveSector.NETWORKS}
                    assertEquals(13,entries.size)
                    assertTrue(entries.all{root.findViewWithTag<View>("drive_app_${it.id}")!=null})
                    opened.finish()
                }
            }
            capture?.let{savePreview("coccinelle-drive-widget",it)}
        }finally{instrument.removeMonitor(monitor)}
    }
    @Test fun radialWidgetFitsSquareAndRectangularSizesWithoutLosingActions(){
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity{activity->
                val density=activity.resources.displayMetrics.density
                for((w,h) in listOf(160f to 170f,190f to 190f,330f to 215f)){
                    val host=DriveWheelWidget.viewsForSize(context,128,w,h).apply(activity,FrameLayout(activity))
                    val width=(w*density).roundToInt();val height=(h*density).roundToInt()
                    host.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    host.layout(0,0,width,height)
                    val wheel=host.findViewById<View>(R.id.drive_widget_disc)
                    assertTrue(wheel.width>0);assertEquals(wheel.width,wheel.height)
                    assertTrue(wheel.width<=minOf(width,height))
                    if(android.os.Build.VERSION.SDK_INT>=31)assertTrue(kotlin.math.abs((DriveWheelWidget.diameter(w,h)*density).roundToInt()-wheel.width)<=1)
                    assertNotNull(host.findViewById<android.widget.ImageView>(R.id.drive_widget_art).drawable)
                    fun position(id:Int):Pair<Float,Float>{
                        val item=host.findViewById<View>(id)
                        assertTrue(item.isClickable&&item.width>0&&item.height>0)
                        assertFalse(item.contentDescription.isNullOrBlank())
                        var x=item.width/2f;var y=item.height/2f;var v:View?=item
                        while(v!=null&&v!==wheel){x+=v.left;y+=v.top;v=v.parent as? View}
                        assertTrue(x in 0f..wheel.width.toFloat()&&y in 0f..wheel.height.toFloat())
                        return x to y
                    }
                    val center=position(R.id.drive_widget_center)
                    val gps=position(R.id.drive_gps);val veh=position(R.id.drive_vehicles);val park=position(R.id.drive_parking)
                    val find=position(R.id.drive_find);val net=position(R.id.drive_networks);val other=position(R.id.drive_services)
                    assertTrue(gps.second<center.second&&find.second>center.second)
                    assertTrue(veh.first>center.first&&veh.second<center.second&&park.first>center.first&&park.second>center.second)
                    assertTrue(other.first<center.first&&other.second<center.second&&net.first<center.first&&net.second>center.second)
                    assertTrue(kotlin.math.abs(gps.first-center.first)<=1&&kotlin.math.abs(find.first-center.first)<=1)
                    if(w==190f&&h==190f)savePreview("coccinelle-radial-widget-3x3",preview(host))
                }
            }
        }
        assertNull(DriveWheelWidget.intent(context,1,null).getStringExtra(DriveWheelActivity.EXTRA_SECTOR))
        for(sector in DriveSector.entries)assertEquals(sector.key,DriveWheelWidget.intent(context,1,sector).getStringExtra(DriveWheelActivity.EXTRA_SECTOR))
    }
    @Test fun realPickerAndOfficialResolutionStayInCurrentProfile(){
        val apps=DriveWheelApps(context)
        val choices=apps.choices()
        assertTrue("Real emulator launcher list",choices.isNotEmpty())
        assertEquals(choices.map{it.component}.distinct().size,choices.size)
        assertTrue(choices.none{it.component.packageName==context.packageName})
        choices.forEach{target->
            @Suppress("DEPRECATION")
            val info=context.packageManager.getActivityInfo(target.component,0)
            assertTrue(info.exported && info.enabled && info.applicationInfo.enabled)
        }
        val gps=DriveWheelCatalog.entries.filter{it.sector==DriveSector.GPS}
        assertEquals(mapOf("maps" to "com.google.android.apps.maps","waze" to "com.waze","abrp" to "com.iternio.abrpapp"),gps.associate{it.id to it.officialPackage})
        // For each app actually installed on the current emulator, the exact Android
        // front door must be exposed by the chooser and must resolve without label guessing.
        gps.forEach{entry->
            val intent=context.packageManager.getLaunchIntentForPackage(entry.officialPackage)
            intent?.component?.let{component->
                assertEquals(component,apps.resolve(entry)?.component)
                assertTrue(choices.any{it.component==component})
            }
        }
        val settings=DriveEntry("settings-test","Settings",DriveSector.GPS,"com.android.settings")
        val settingsIntent=context.packageManager.getLaunchIntentForPackage(settings.officialPackage)
        assertNotNull("Emulator settings front door",settingsIntent?.component)
        assertEquals(settingsIntent?.component,apps.resolve(settings)?.component)
        assertTrue(choices.any{it.component==settingsIntent?.component})
        val missing=DriveEntry("missing-test","Missing",DriveSector.GPS,"fr.deckandroid.unavailable.testfixture")
        assertNull(apps.resolve(missing))
        assertTrue(apps.failureMessage(missing).contains("profil courant"))
        assertTrue(apps.failureMessage(missing).contains(missing.officialPackage))
        assertFalse(apps.launch(missing))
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
    @Test fun continuousFingerAndShortTapAtBothLevelsAndNeutralCancellation(){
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
                capture(scenario,"coccinelle-v127-annulus")
                // Cancel on sector change and return to center, before 300 ms dwell.
                var down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,start,down);pointer(MotionEvent.ACTION_MOVE,gps,down)
                SystemClock.sleep(70);pointer(MotionEvent.ACTION_MOVE,vehicle,down);SystemClock.sleep(70)
                pointer(MotionEvent.ACTION_MOVE,start,down);SystemClock.sleep(420)
                assertCategory("drive_sector_gps");pointer(MotionEvent.ACTION_CANCEL,start,down)
                // Tap near the outside edge, not within the icon/label.
                var edge=gps
                scenario.onActivity{activity->
                    val layer=activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("drive_annulus")
                    val d=activity.resources.displayMetrics.density
                    val radius=minOf(layer.width,layer.height)/2f-10*d
                    edge=start.first to (start.second-radius)
                }
                tap(edge);awaitCenter(scenario,"drive_app_maps");assertTrue(launched.isEmpty())
                capture(scenario,"coccinelle-v127-submenu")
                tap(awaitCenter(scenario,"drive_center_handle"));awaitCenter(scenario,"drive_sector_gps")
                // One uninterrupted pointer from the center to the category and then to Waze.
                val start2=awaitCenter(scenario,"drive_center_handle");val gps2=awaitCenter(scenario,"drive_sector_gps")
                down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,start2,down);pointer(MotionEvent.ACTION_MOVE,gps2,down)
                SystemClock.sleep(420);val waze=awaitCenter(scenario,"drive_app_waze")
                // Stationary finger now over a new sector must not arm anything.
                SystemClock.sleep(500);assertTrue(launched.isEmpty())
                pointer(MotionEvent.ACTION_MOVE,gps2,down);SystemClock.sleep(420);assertTrue(launched.isEmpty())
                pointer(MotionEvent.ACTION_MOVE,waze,down);SystemClock.sleep(420);instrument.waitForIdleSync()
                assertEquals(listOf("waze"),launched)
            }
            ActivityScenario.launch<DriveWheelActivity>(Intent(context,DriveWheelActivity::class.java).putExtra(DriveWheelActivity.EXTRA_SECTOR,"gps")).use{scenario->
                scenario.onActivity{active=it}
                val center=awaitCenter(scenario,"drive_center_handle");val maps=awaitCenter(scenario,"drive_app_maps")
                val down=SystemClock.uptimeMillis();pointer(MotionEvent.ACTION_DOWN,center,down);pointer(MotionEvent.ACTION_MOVE,maps,down)
                SystemClock.sleep(70);pointer(MotionEvent.ACTION_MOVE,center,down);SystemClock.sleep(420);assertEquals(listOf("waze"),launched)
                pointer(MotionEvent.ACTION_CANCEL,center,down)
                tap(maps);instrument.waitForIdleSync();assertEquals(listOf("waze","maps"),launched)
            }
        }finally{DriveWheelTestHooks.resolve=null;DriveWheelTestHooks.launch=null}
    }

    @Test fun denseRechargeUsesAllThirteenWedgesAndDarkThemePreview() {
        val mode=requireNotNull(context.getSystemService(android.app.UiModeManager::class.java))
        val launched=mutableListOf<String>()
        DriveWheelTestHooks.resolve={entry->DriveLaunchTarget(ComponentName("test.synthetic",entry.id),entry.label)}
        DriveWheelTestHooks.launch={target->launched.add(target.component.className);true}
        if(android.os.Build.VERSION.SDK_INT>=31)mode.setApplicationNightMode(android.app.UiModeManager.MODE_NIGHT_YES)
        try{
            ActivityScenario.launch<DriveWheelActivity>(Intent(context,DriveWheelActivity::class.java).putExtra(DriveWheelActivity.EXTRA_SECTOR,"networks")).use{scenario->
                instrument.waitForIdleSync()
                var image:ByteArray?=null
                var widgetImage:ByteArray?=null
                scenario.onActivity{activity->
                    val root=activity.findViewById<View>(android.R.id.content)
                    val entries=DriveWheelCatalog.entries.filter{it.sector==DriveSector.NETWORKS}
                    assertEquals(13,entries.size)
                    assertNotNull(root.findViewWithTag<View>("drive_annulus"))
                    assertNull(root.findViewWithTag<View>("drive_next"))
                    assertTrue(entries.all{root.findViewWithTag<View>("drive_app_${it.id}")?.isLaidOut==true})
                    assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES,activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    image=preview(root)
                    val widget=DriveWheelWidget.viewsForSize(context,127,290f,190f).apply(activity,FrameLayout(activity))
                    val density=activity.resources.displayMetrics.density
                    val width=(290*density).toInt();val height=(190*density).toInt()
                    widget.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    widget.layout(0,0,width,height)
                    val glyphs=listOf(R.id.drive_services_glyph,R.id.drive_gps_glyph,R.id.drive_vehicles_glyph,R.id.drive_networks_glyph,R.id.drive_find_glyph,R.id.drive_parking_glyph)
                    assertTrue(glyphs.all{widget.findViewById<android.widget.ImageView>(it).drawable!=null})
                    widgetImage=preview(widget)
                    // Both rings are real accessible selections, including the final network.
                    val target=root.findViewWithTag<View>("drive_app_lidl")
                    val origin=IntArray(2);activity.window.decorView.getLocationOnScreen(origin)
                    val loc=IntArray(2);target.getLocationOnScreen(loc)
                    val x=loc[0]+target.width/2f-origin[0];val y=loc[1]+target.height/2f-origin[1]
                    val now=SystemClock.uptimeMillis()
                    for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                        val ev=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0)
                        ev.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                        assertTrue(activity.dispatchTouchEvent(ev));ev.recycle()
                    }
                }
                image?.let{savePreview("coccinelle-v127-dense-dark",it)}
                widgetImage?.let{savePreview("coccinelle-v127-widget-dark",it)}
                assertEquals(listOf("lidl"),launched)
            }
        }finally{
            DriveWheelTestHooks.resolve=null;DriveWheelTestHooks.launch=null
            if(android.os.Build.VERSION.SDK_INT>=31)mode.setApplicationNightMode(android.app.UiModeManager.MODE_NIGHT_AUTO)
        }
    }
}
