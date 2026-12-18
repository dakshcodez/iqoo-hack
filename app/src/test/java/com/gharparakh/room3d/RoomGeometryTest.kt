package com.gharparakh.room3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class RoomGeometryTest {

    @get:Rule val tmp = TemporaryFolder()

    private val eps = 1e-9

    @Test fun rectangleAreaAndPerimeter() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        assertEquals(12.0, g.area, eps)
        assertEquals(14.0, g.perimeter, eps)
        assertTrue(g.problems().isEmpty())
    }

    @Test fun lShapedAreaAndPerimeter() {
        // 4 x 4 square with a 2 x 2 bite out of one corner: 12 m², perimeter still 16 m.
        val corners = listOf(Corner(0.0, 0.0), Corner(4.0, 0.0), Corner(4.0, 2.0), Corner(2.0, 2.0), Corner(2.0, 4.0), Corner(0.0, 4.0))
        val g = RoomGeometry(source = GeometrySource.AR, corners = corners, ceilingHeight = 3.0)
        assertEquals(12.0, g.area, eps)
        assertEquals(16.0, g.perimeter, eps)
    }

    @Test fun areaIgnoresWinding() {
        val ccw = RoomGeometry.rectangle(5.0, 2.0, 3.0)
        val cw = ccw.copy(corners = ccw.corners.reversed())
        assertEquals(ccw.area, cw.area, eps)
    }

    @Test fun wallsCloseTheOutline() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        val walls = g.walls
        assertEquals(4, walls.size)
        assertEquals(listOf(4.0, 3.0, 4.0, 3.0), walls.map { it.length })
        assertEquals(g.corners[3], walls[3].start)
        assertEquals(g.corners[0], walls[3].end)
        walls.forEachIndexed { i, w -> assertEquals(i, w.index) }
    }

    @Test fun pinPositionFollowsItsWall() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8).withPin(WallPin("f1", wall = 1, along = 1.0, height = 1.5))
        val p = g.pinPosition(g.pins.single())!!
        // Wall 1 runs from (4, 0) to (4, 3).
        assertEquals(4.0, p.x, eps)
        assertEquals(1.0, p.y, eps)
        assertEquals(1.5, p.z, eps)
        assertNull(g.pinPosition(WallPin("f2", wall = 9, along = 0.0, height = 0.0)))
    }

    @Test fun eachFindingHasOnePin() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
            .withPin(WallPin("f1", 0, 1.0, 1.0))
            .withPin(WallPin("f1", 2, 2.0, 0.5))
        assertEquals(listOf(WallPin("f1", 2, 2.0, 0.5)), g.pins)
        assertTrue(g.withoutPin("f1").pins.isEmpty())
    }

    @Test fun rayFromRoomCentreHitsTheFacingWall() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        // Standing at the centre at eye height, looking straight along +x at wall 1.
        val pin = RoomRaycast.pinFor(g, "f1", Vec3(2.0, 1.5, 1.6), Vec3(1.0, 0.0, 0.0))!!
        assertEquals(1, pin.wall)
        assertEquals(1.5, pin.along, eps)
        assertEquals(1.6, pin.height, eps)
    }

    @Test fun rayLookingDownTowardsAWallLandsLower() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        // Looking along -y at wall 0 (y = 0), 1.5 m away, dropping 0.5 m over that distance.
        val hit = RoomRaycast.hitWall(g, Vec3(1.0, 1.5, 1.6), Vec3(0.0, -1.5, -0.5))!!
        assertEquals(0, hit.wall)
        assertEquals(1.0, hit.along, eps)
        assertEquals(1.1, hit.height, 1e-9)
    }

    @Test fun rayAboveTheCeilingMissesButMeasuresIt() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.5)
        val origin = Vec3(2.0, 1.5, 1.5)
        val dir = Vec3(2.0, 0.0, 1.5) // meets wall 1 at z = 3.0
        assertNull(RoomRaycast.hitWall(g, origin, dir))
        assertEquals(3.0, RoomRaycast.ceilingFrom(g, origin, dir)!!, eps)
    }

    @Test fun rayAwayFromEveryWallMisses() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        assertNull(RoomRaycast.hitWall(g, Vec3(2.0, 1.5, 1.0), Vec3(0.0, 0.0, 1.0)))
        // From outside, looking away from the room.
        assertNull(RoomRaycast.hitWall(g, Vec3(10.0, 1.5, 1.0), Vec3(1.0, 0.0, 0.0)))
    }

    @Test fun nearestWallWins() {
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        // From outside on the -x side, the ray crosses wall 3 (x = 0) before wall 1 (x = 4).
        val hit = RoomRaycast.hitWall(g, Vec3(-1.0, 1.0, 1.0), Vec3(1.0, 0.0, 0.0))!!
        assertEquals(3, hit.wall)
        // Wall 3 runs from (0, 3) to (0, 0), so y = 1 is 2 m along it.
        assertEquals(2.0, hit.along, eps)
    }

    @Test fun floorPointsBecomeARoomFrame() {
        // A 4 x 3 room drawn clockwise in a rotated, shifted world frame.
        val angle = PI / 5
        fun world(x: Double, y: Double) = Corner(7.0 + x * cos(angle) - y * sin(angle), -2.0 + x * sin(angle) + y * cos(angle))
        val clockwise = listOf(world(0.0, 0.0), world(0.0, 3.0), world(4.0, 3.0), world(4.0, 0.0))
        val (g, frame) = RoomGeometry.fromFloorPoints(clockwise, 2.7)
        assertEquals(GeometrySource.AR, g.source)
        assertEquals(12.0, g.area, 1e-9)
        assertTrue("outline is counter-clockwise", RoomGeometry.signedArea(g.corners) > 0)
        assertEquals(0.0, g.corners[0].x, 1e-9)
        assertEquals(0.0, g.corners[0].y, 1e-9)
        assertEquals(0.0, g.corners[1].y, 1e-9) // wall 0 lies on +x
        assertEquals(4.0, g.corners[1].x, 1e-9) // after re-ordering, the first wall is the 4 m side
        // The frame maps back to the world.
        val back = frame.toWorld(g.corners[2])
        val expected = clockwise.minByOrNull { (it.x - back.x) * (it.x - back.x) + (it.y - back.y) * (it.y - back.y) }!!
        assertEquals(expected.x, back.x, 1e-9)
        assertEquals(expected.y, back.y, 1e-9)
    }

    @Test fun worldRayInRoomFrameHitsTheSameWall() {
        // ARCore world: floor at y = -1.4, room corners at world (x, z).
        val floorY = -1.4
        val worldXz = listOf(Corner(0.0, 0.0), Corner(4.0, 0.0), Corner(4.0, -3.0), Corner(0.0, -3.0))
        val floor = worldXz.map { Corner(it.x, -it.y) } // world (x, -z)
        val (g, frame) = RoomGeometry.fromFloorPoints(floor, 2.8)
        // Camera at world (2, 0.2, -1.5), looking along world +x: should meet the wall at world x = 4.
        val origin = frame.worldToRoom(Vec3(2.0, 0.2, -1.5), floorY)
        val dir = frame.worldDirToRoom(Vec3(1.0, 0.0, 0.0))
        val hit = RoomRaycast.hitWall(g, origin, dir)!!
        assertEquals(1.6, hit.height, 1e-9)
        val wall = g.walls[hit.wall]
        val worldHit = frame.toWorld(wall.pointAt(hit.along))
        assertEquals(4.0, worldHit.x, 1e-9)
        assertEquals(1.5, worldHit.y, 1e-9) // world z = -1.5, stored as -z
    }

    @Test fun problemsAreReported() {
        assertTrue(GeometryProblem.TOO_FEW_CORNERS in RoomGeometry(source = GeometrySource.AR, corners = listOf(Corner(0.0, 0.0), Corner(1.0, 0.0)), ceilingHeight = 2.7).problems())
        val bowtie = listOf(Corner(0.0, 0.0), Corner(3.0, 3.0), Corner(3.0, 0.0), Corner(0.0, 3.0))
        assertTrue(GeometryProblem.SELF_INTERSECTING in RoomGeometry(source = GeometrySource.AR, corners = bowtie, ceilingHeight = 2.7).problems())
        assertTrue(GeometryProblem.TOO_SMALL in RoomGeometry.rectangle(0.5, 0.5, 2.7).problems())
        assertTrue(GeometryProblem.CEILING_OUT_OF_RANGE in RoomGeometry.rectangle(4.0, 3.0, 9.0).problems())
        assertTrue(GeometryProblem.PIN_OFF_WALL in RoomGeometry.rectangle(4.0, 3.0, 2.7).withPin(WallPin("f", 0, 5.0, 1.0)).problems())
    }

    @Test fun manualSizesAreValidated() {
        assertEquals(emptySet<ManualSize.Field>(), ManualSize.invalidFields("4.2", "3,1", "2.9"))
        assertEquals(setOf(ManualSize.Field.LENGTH), ManualSize.invalidFields("0.3", "3", "2.9"))
        assertEquals(setOf(ManualSize.Field.WIDTH, ManualSize.Field.HEIGHT), ManualSize.invalidFields("4", "abc", "12"))
        assertEquals(setOf(ManualSize.Field.HEIGHT), ManualSize.invalidFields("4", "3", ""))
        assertNull(ManualSize.toGeometry("4", "3", "1.0"))
        val g = ManualSize.toGeometry("4.2", "3,1", "2.9")!!
        assertEquals(GeometrySource.MANUAL, g.source)
        assertEquals(4.2 * 3.1, g.area, 1e-9)
        assertEquals(2.9, g.ceilingHeight, eps)
    }

    @Test fun jsonRoundTrip() {
        val g = RoomGeometry.rectangle(4.25, 3.1, 2.75, GeometrySource.AR)
            .withPin(WallPin("finding-1", 2, 1.2, 0.4))
        val text = RoomGeometryStore.encode(g)
        assertTrue(text.contains("\"ceiling_height\""))
        assertTrue(text.contains("\"finding_id\""))
        assertTrue(text.contains("\"source\":\"ar\""))
        assertEquals(g, RoomGeometryStore.decode(text))
    }

    @Test fun jsonIgnoresFieldsFromALaterVersion() {
        val text = """{"version":2,"source":"manual","corners":[{"x":0,"y":0},{"x":3,"y":0},{"x":3,"y":3}],"ceiling_height":2.7,"doors":[]}"""
        val g = RoomGeometryStore.decode(text)
        assertEquals(2, g.version)
        assertEquals(4.5, g.area, eps)
        assertTrue(g.pins.isEmpty())
    }

    @Test fun storeSavesLoadsAndDeletesPerRoom() {
        val store = RoomGeometryStore(tmp.root)
        val g = RoomGeometry.rectangle(4.0, 3.0, 2.8)
        assertNull(store.load("insp", "room-a"))
        store.save("insp", "room-a", g)
        store.save("insp", "room-a", g.withPin(WallPin("f", 0, 1.0, 1.0)))
        assertEquals(1, store.load("insp", "room-a")!!.pins.size)
        assertEquals(setOf("room-a"), store.loadAll("insp", listOf("room-a", "room-b")).keys)
        assertTrue(store.file("insp", "room-a").path.replace('\\', '/').endsWith("inspections/insp/rooms/room-a/geometry.json"))
        store.delete("insp", "room-a")
        assertNull(store.load("insp", "room-a"))
    }

    @Test fun screenRayThroughCentreLooksForward() {
        // Identity view, simple perspective: the centre ray goes along -z.
        val view = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        val n = 0.1f
        val f = 100f
        val proj = FloatArray(16).also {
            it[0] = 1f; it[5] = 1f
            it[10] = -(f + n) / (f - n); it[11] = -1f
            it[14] = -2f * f * n / (f - n)
        }
        val (origin, dir) = Mat4.screenRay(view, proj, 500f, 400f, 1000, 800)!!
        assertEquals(0.0, origin.x, 1e-5)
        assertEquals(0.0, origin.y, 1e-5)
        assertEquals(-1.0, dir.z, 1e-5)
        // The right edge of the view, at 45 degrees for this projection.
        val (_, right) = Mat4.screenRay(view, proj, 1000f, 400f, 1000, 800)!!
        assertEquals(right.x, -right.z, 1e-4)
        assertNotNull(Mat4.invert(proj))
    }
}
