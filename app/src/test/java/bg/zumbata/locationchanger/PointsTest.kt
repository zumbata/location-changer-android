package bg.zumbata.locationchanger

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PointsTest {
    @Test fun parsesQuotedAndHeader() {
        val pts = parsePoints("name,lat,long\n\"[ 1 ] A, B\",41.5,23.4\n\"X \"\"Y\"\"\",1,2\nbad,row\n")
        assertEquals(listOf(Point("[ 1 ] A, B", 41.5, 23.4), Point("X \"Y\"", 1.0, 2.0)), pts)
    }

    @Test fun parsesBundledFile() {
        val pts = parsePoints(File("src/main/assets/points.csv").readText())
        assertEquals(235, pts.size)
        assertEquals("[ '19б ] Регионален исторически музей, Дечкова къща", pts.first { it.name.contains("Дечкова") }.name)
    }
}
