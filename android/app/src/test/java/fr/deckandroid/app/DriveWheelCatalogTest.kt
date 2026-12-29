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
    @Test fun annulusMatchesSectorsAndNeutralBoundaries() {
        for(count in 1..6) {
            val p=DriveWheelGeometry.place(360f,520f,count,1f)!!
            assertTrue(p.rects.all{it.x>=0&&it.y>=0&&it.x+it.width<=360&&it.y+it.height<=520})
            p.rects.forEachIndexed{i,r->
                assertEquals(i,DriveWheelGeometry.hit(p,r.x+r.width/2,r.y+r.height/2))
                val a=-Math.PI/2+i*2*Math.PI/count
                val radius=p.outer-3
                assertEquals(i,DriveWheelGeometry.hit(p,p.center.x+(radius*kotlin.math.cos(a)).toFloat(),p.center.y+(radius*kotlin.math.sin(a)).toFloat()))
                val gap=a+Math.PI/count
                val middle=(p.inner+p.outer)/2
                assertNull(DriveWheelGeometry.hit(p,p.center.x+(middle*kotlin.math.cos(gap)).toFloat(),p.center.y+(middle*kotlin.math.sin(gap)).toFloat()))
            }
            assertTrue(DriveWheelGeometry.isCenter(p,p.center.x,p.center.y))
            assertNull(DriveWheelGeometry.hit(p,p.center.x,p.center.y))
            assertNull(DriveWheelGeometry.hit(p,-10f,-10f))
        }
        assertNull(DriveWheelGeometry.place(170f,170f,6,1f))
        assertEquals(700L,DriveWheelGeometry.HOLD_MS)
    }
}
