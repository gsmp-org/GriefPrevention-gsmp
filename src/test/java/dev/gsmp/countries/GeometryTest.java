package dev.gsmp.countries;

import dev.gsmp.countries.geometry.Direction;
import dev.gsmp.countries.geometry.DistanceMetric;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.geometry.ZoneShape;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeometryTest
{
    @Test
    void areaAndCentering()
    {
        Rect r = Rect.centered(100, -50, 21);
        assertThat(r).isEqualTo(new Rect(90, -60, 110, -40));
        assertThat(r.width()).isEqualTo(21);
        assertThat(r.area()).isEqualTo(441);
        assertThat(Rect.ofCorners(5, 5, 1, 2)).isEqualTo(new Rect(1, 2, 5, 5));
        assertThatThrownBy(() -> new Rect(2, 0, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void intersectsAndAdjacent()
    {
        Rect a = new Rect(0, 0, 10, 10);
        assertThat(a.intersects(new Rect(10, 10, 20, 20))).isTrue();
        assertThat(a.intersects(new Rect(11, 0, 20, 10))).isFalse();
        assertThat(a.isAdjacent(new Rect(11, 0, 20, 10))).isTrue();
        assertThat(a.isAdjacent(new Rect(11, 11, 20, 20))).as("corner contact only").isFalse();
        assertThat(a.isAdjacent(new Rect(5, 5, 6, 6))).as("overlap is not adjacency").isFalse();
    }

    @Test
    void edgeDistanceBothMetrics()
    {
        Rect a = new Rect(0, 0, 10, 10);
        Rect b = new Rect(40, 50, 60, 70); // gap dx=30, dz=40
        assertThat(a.edgeDistance(b, DistanceMetric.EUCLIDEAN)).isEqualTo(50.0);
        assertThat(a.edgeDistance(b, DistanceMetric.CHEBYSHEV)).isEqualTo(40.0);
        assertThat(a.edgeDistance(new Rect(5, 5, 6, 6), DistanceMetric.EUCLIDEAN)).isZero();
        assertThat(a.edgeDistance(new Rect(11, 0, 12, 1), DistanceMetric.CHEBYSHEV)).isEqualTo(1.0);
        // symmetric
        assertThat(b.edgeDistance(a, DistanceMetric.EUCLIDEAN)).isEqualTo(50.0);
    }

    @Test
    void circleZoneRectCrossesWithAllCornersOutside()
    {
        ProtectedZone zone = new ProtectedZone(0, 0, 200, ZoneShape.CIRCLE);
        // wide thin strip crossing the circle: all four corners are far outside radius 200
        Rect strip = new Rect(-1000, -3, 1000, 3);
        assertThat(strip.intersectsProtectedZone(zone)).isTrue();
        // tall strip too
        assertThat(new Rect(-3, -1000, 3, 1000).intersectsProtectedZone(zone)).isTrue();
    }

    @Test
    void circleZoneBoundaries()
    {
        ProtectedZone zone = new ProtectedZone(0, 0, 200, ZoneShape.CIRCLE);
        assertThat(new Rect(200, 0, 300, 10).intersectsProtectedZone(zone)).as("touches at exactly r").isTrue();
        assertThat(new Rect(201, 0, 300, 10).intersectsProtectedZone(zone)).isFalse();
        // diagonal: corner at (142,142) is 200.8 away => outside, (141,141) is 199.4 => inside
        assertThat(new Rect(142, 142, 300, 300).intersectsProtectedZone(zone)).isFalse();
        assertThat(new Rect(141, 141, 300, 300).intersectsProtectedZone(zone)).isTrue();
        // rect fully containing the zone
        assertThat(new Rect(-500, -500, 500, 500).intersectsProtectedZone(zone)).isTrue();
        // zone with offset centre
        ProtectedZone off = new ProtectedZone(1000, -1000, 50, ZoneShape.CIRCLE);
        assertThat(new Rect(0, 0, 10, 10).intersectsProtectedZone(off)).isFalse();
        assertThat(new Rect(1049, -1000, 1100, -990).intersectsProtectedZone(off)).isTrue();
    }

    @Test
    void squareZone()
    {
        ProtectedZone zone = new ProtectedZone(0, 0, 200, ZoneShape.SQUARE);
        // inside the square bounding box corner area but outside the circle
        assertThat(new Rect(150, 150, 190, 190).intersectsProtectedZone(zone)).isTrue();
        assertThat(new Rect(201, -5, 220, 5).intersectsProtectedZone(zone)).isFalse();
        assertThat(new Rect(200, 200, 220, 220).intersectsProtectedZone(zone)).isTrue();
        assertThat(new Rect(-1000, 100, 1000, 110).intersectsProtectedZone(zone)).isTrue();
    }

    @Test
    void zoneDistanceToEdge()
    {
        ProtectedZone c = new ProtectedZone(0, 0, 100, ZoneShape.CIRCLE);
        assertThat(c.distanceToEdge(130, 0)).isEqualTo(30.0);
        assertThat(c.distanceToEdge(0, 0)).isEqualTo(-100.0);
        ProtectedZone s = new ProtectedZone(0, 0, 100, ZoneShape.SQUARE);
        assertThat(s.distanceToEdge(120, 50)).isEqualTo(20.0);
    }

    @Test
    void expandAndShrink()
    {
        Rect r = new Rect(0, 0, 9, 9);
        assertThat(r.expand(Direction.NORTH, 5)).isEqualTo(new Rect(0, -5, 9, 9));
        assertThat(r.expand(Direction.SOUTH, 5)).isEqualTo(new Rect(0, 0, 9, 14));
        assertThat(r.expand(Direction.EAST, 2)).isEqualTo(new Rect(0, 0, 11, 9));
        assertThat(r.expand(Direction.WEST, 2)).isEqualTo(new Rect(-2, 0, 9, 9));
        assertThat(r.expand(Direction.ALL, 1)).isEqualTo(new Rect(-1, -1, 10, 10));
        assertThat(r.expand(Direction.ALL, -2)).isEqualTo(new Rect(2, 2, 7, 7));
        assertThatThrownBy(() -> r.expand(Direction.EAST, -10)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Direction.parse("north")).contains(Direction.NORTH);
        assertThat(Direction.parse("up")).isEmpty();
    }

    @Test
    void unionOnlyWhenRectangle()
    {
        Rect a = new Rect(0, 0, 9, 9);
        assertThat(a.unionIfRectangle(new Rect(10, 0, 19, 9))).isEqualTo(new Rect(0, 0, 19, 9));
        assertThat(a.unionIfRectangle(new Rect(0, 5, 9, 20))).isEqualTo(new Rect(0, 0, 9, 20));
        assertThat(a.unionIfRectangle(new Rect(2, 2, 3, 3))).isEqualTo(a);
        assertThat(a.unionIfRectangle(new Rect(10, 0, 19, 5))).as("L shape").isNull();
        assertThat(a.unionIfRectangle(new Rect(20, 0, 29, 9))).as("gap").isNull();
        assertThat(a.unionIfRectangle(new Rect(5, 5, 15, 15))).as("overlap L").isNull();
    }
}
