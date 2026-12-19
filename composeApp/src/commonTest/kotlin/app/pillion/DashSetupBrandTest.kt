package app.pillion

import app.pillion.core.DashDeviceBrand
import app.pillion.core.classifyDeviceBrand
import kotlin.test.Test
import kotlin.test.assertEquals

class DashSetupBrandTest {

    @Test
    fun classifyDeviceBrandDetectsMajorAndroidManufacturersAndSubBrands() {
        assertEquals(DashDeviceBrand.SAMSUNG, classifyDeviceBrand("samsung", "samsung"))
        assertEquals(DashDeviceBrand.SAMSUNG, classifyDeviceBrand("Samsung", null))

        assertEquals(DashDeviceBrand.XIAOMI, classifyDeviceBrand("Xiaomi", "Redmi"))
        assertEquals(DashDeviceBrand.XIAOMI, classifyDeviceBrand("Xiaomi", "POCO"))
        assertEquals(DashDeviceBrand.XIAOMI, classifyDeviceBrand(null, "poco"))
        assertEquals(DashDeviceBrand.XIAOMI, classifyDeviceBrand("REDMI", null))

        assertEquals(DashDeviceBrand.MOTOROLA, classifyDeviceBrand("motorola", "motorola"))
        assertEquals(DashDeviceBrand.MOTOROLA, classifyDeviceBrand("Motorola Mobility", "moto"))
        assertEquals(DashDeviceBrand.MOTOROLA, classifyDeviceBrand(null, "moto"))

        assertEquals(DashDeviceBrand.GENERIC, classifyDeviceBrand("Google", "google"))
        assertEquals(DashDeviceBrand.GENERIC, classifyDeviceBrand("OnePlus", "OnePlus"))
        assertEquals(DashDeviceBrand.GENERIC, classifyDeviceBrand(null, null))
        assertEquals(DashDeviceBrand.GENERIC, classifyDeviceBrand("", ""))
    }
}
