package fr.deckandroid.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class DriveLaunchTarget(val component: ComponentName,val label: String)

/** No package inventory is transmitted, and no account/service API is used.
 * Explicit overrides/custom shortcuts are device-local and excluded from backup. */
internal class DriveWheelApps(private val context: Context) {
    private val pm=context.packageManager
    private val file=AtomicFile(File(context.noBackupFilesDir,"drive-wheel.json"))
    companion object { private val lock=Any() }
    private fun read(): JSONObject = synchronized(lock) { runCatching { JSONObject(file.readFully().toString(Charsets.UTF_8)) }.getOrElse { JSONObject() } }
    private fun update(change:(JSONObject)->Unit) = synchronized(lock) {
        val root=read();change(root)
        val out=file.startWrite()
        try { out.write(root.toString().toByteArray(Charsets.UTF_8)); file.finishWrite(out) }
        catch(e:Exception) { file.failWrite(out);throw e }
    }
    fun entries(sector: DriveSector): List<DriveEntry> {
        val array=read().optJSONArray("custom") ?: JSONArray()
        val extras=(0 until array.length()).mapNotNull{ array.optJSONObject(it) }.mapNotNull{ row ->
            val kind=DriveSector.fromKey(row.optString("sector")) ?: return@mapNotNull null
            val id=row.optString("id");val label=row.optString("label")
            if (!id.startsWith("custom-") || label.isBlank()) null else DriveEntry(id,label,kind,custom=true)
        }.distinctBy { it.id }.filter { it.sector==sector }
        return DriveWheelCatalog.entries.filter { it.sector==sector } + extras
    }
    private fun launchers(pkg:String?=null):List<DriveLaunchTarget> {
        val query=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        if(pkg!=null)query.setPackage(pkg)
        @Suppress("DEPRECATION")
        return runCatching { pm.queryIntentActivities(query,0) }.getOrDefault(emptyList()).mapNotNull{ item ->
            val info=item.activityInfo ?: return@mapNotNull null
            if (info.packageName==context.packageName || !info.exported || !info.enabled || !info.applicationInfo.enabled) return@mapNotNull null
            val label=runCatching { item.loadLabel(pm).toString().trim() }.getOrDefault(info.packageName)
            DriveLaunchTarget(ComponentName(info.packageName,info.name),label.take(100))
        }.distinctBy { it.component }.sortedWith(compareBy({it.label.lowercase()},{it.component.flattenToString()}))
    }
    /** Full list is read only after the user opens the local chooser. */
    fun choices()=launchers()
    fun resolve(entry:DriveEntry):DriveLaunchTarget? {
        if((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) && DriveWheelTestHooks.resolve!=null)return DriveWheelTestHooks.resolve!!.invoke(entry)
        val overrides=read().optJSONObject("overrides")
        if(overrides?.has(entry.id)==true) {
            val component=ComponentName.unflattenFromString(overrides.optString(entry.id)) ?: return null
            return launchers(component.packageName).singleOrNull{it.component==component}
        }
        if(entry.officialPackage.isBlank())return null
        val available=launchers(entry.officialPackage)
        if(available.size==1)return available.single()
        // Multiple launcher activities are not guessed. Only the package manager's own default
        // is accepted if it is one of the exported launcher components.
        val preferred=runCatching { pm.getLaunchIntentForPackage(entry.officialPackage)?.component }.getOrNull()
        return available.singleOrNull { it.component==preferred }
    }
    fun setOverride(entry:DriveEntry,target:DriveLaunchTarget) {
        require(launchers(target.component.packageName).any{it.component==target.component})
        update{ root ->
            val overrides=root.optJSONObject("overrides") ?: JSONObject()
            overrides.put(entry.id,target.component.flattenToString());root.put("overrides",overrides)
        }
    }
    fun reset(entry:DriveEntry) { if(!entry.custom)update{root -> root.optJSONObject("overrides")?.remove(entry.id)} }
    fun add(sector:DriveSector,target:DriveLaunchTarget):Boolean {
        if(!launchers(target.component.packageName).any{it.component==target.component})return false
        if(entries(sector).any{resolve(it)?.component==target.component})return false
        if(entries(sector).size>=40)return false
        val id="custom-"+UUID.randomUUID()
        update{root ->
            val extras=root.optJSONArray("custom") ?: JSONArray();extras.put(JSONObject().put("id",id).put("label",target.label).put("sector",sector.key));root.put("custom",extras)
            val overrides=root.optJSONObject("overrides") ?: JSONObject();overrides.put(id,target.component.flattenToString());root.put("overrides",overrides)
        }
        return true
    }
    fun remove(entry:DriveEntry){
        if(!entry.custom)return
        update{root ->
            val old=root.optJSONArray("custom") ?: JSONArray()
            root.put("custom",JSONArray().apply { for(i in 0 until old.length()){ val row=old.optJSONObject(i) ?: continue;if(row.optString("id")!=entry.id)put(row) } })
            root.optJSONObject("overrides")?.remove(entry.id)
        }
    }
    fun icon(target:DriveLaunchTarget):Drawable? = runCatching { pm.getActivityIcon(target.component) }.getOrNull()
    fun bitmap(target:DriveLaunchTarget,size:Int=54):Bitmap? = icon(target)?.let{ drawable -> runCatching{
        Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888).also{ b ->
            drawable.setBounds(0,0,size,size);drawable.draw(Canvas(b))
        }
    }.getOrNull() }
    fun launch(entry:DriveEntry):Boolean {
        val target=resolve(entry) ?: return false
        if((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) && DriveWheelTestHooks.launch!=null)return DriveWheelTestHooks.launch!!.invoke(target)
        val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(target.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching{context.startActivity(intent);true}.getOrDefault(false)
    }
}
/** Instrumentation-only seam, never accepted from an Intent or used in release builds. */
internal object DriveWheelTestHooks {
    var resolve:((DriveEntry)->DriveLaunchTarget?)? = null
    var launch:((DriveLaunchTarget)->Boolean)? = null
}
