package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test

class DriveWheelCatalogTest {
    @Test fun exactCatalogueAndPagination() {
        val entries=DriveWheelCatalog.entries
        assertEquals(29,entries.size)
        assertEquals(29,entries.map{it.id}.distinct().size)
        assertEquals(29,entries.map{it.officialPackage}.distinct().size)
        assertEquals("com.iternio.abrpapp",entries.single{it.id=="abrp"}.officialPackage)
        assertEquals("com.kia.oneapp.eu",entries.single{it.id=="kia"}.officialPackage)
        assertEquals("com.macif.mobile.application.android",entries.single{it.id=="macif"}.officialPackage)
        val network=entries.filter{it.sector==DriveSector.NETWORKS}
        assertEquals(13,network.size)
        assertEquals(listOf("maps","waze","abrp"),entries.filter{it.sector==DriveSector.GPS}.map{it.id})
        assertEquals(setOf("kia","hyundai","macif"),entries.filter{it.sector==DriveSector.VEHICLES}.map{it.id}.toSet())
        assertTrue(network.map{it.id}.containsAll(listOf("tesla","lidl")))
        assertEquals(DriveSector.FIND,entries.single{it.id=="andcharge"}.sector)
        assertEquals(DriveSector.PARKING,entries.single{it.id=="ulys"}.sector)
        assertEquals(3,DriveWheelCatalog.pageCount(network))
        assertEquals(network,(0..2).flatMap{DriveWheelCatalog.page(network,it)})
        assertTrue(DriveWheelCatalog.page(network,3).isEmpty())
    }
    @Test fun radialGeometryClampsAndRejectsUnsafeReleases() {
        val p=DriveWheelGeometry.place(360f,520f,6,95f,72f,115f,5f,5f)!!
        assertTrue(p.rects.all{it.x>=0&&it.y>=0&&it.x+it.width<=360&&it.y+it.height<=520})
        p.rects.forEachIndexed{i,r->
            assertEquals(i,DriveWheelGeometry.hit(p,r.x+r.width/2,r.y+r.height/2,true,34f))
            assertNull(DriveWheelGeometry.hit(p,r.x+r.width/2,r.y+r.height/2,false,34f))
        }
        assertNull(DriveWheelGeometry.hit(p,p.center.x,p.center.y,true,34f))
        assertNull(DriveWheelGeometry.direction(p,p.center.x,p.center.y,6,40f))
        p.rects.forEachIndexed{i,r->assertEquals(i,DriveWheelGeometry.direction(p,r.x+r.width/2,r.y+r.height/2,6,40f))}
        assertNull(DriveWheelGeometry.hit(p,-10f,-10f,true,34f))
        assertNull(DriveWheelGeometry.place(170f,170f,6,80f,62f,115f))
        assertEquals(2000L,DriveWheelGeometry.HOLD_MS)
    }
}
