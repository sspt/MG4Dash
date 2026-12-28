package app.mg4dash.showroom

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * First-generation MG4 Electric exterior in metres. X points toward the nose, Y up, Z across the car.
 * The body follows the 4,287 mm length, 1,836 mm width and 2,705 mm wheelbase of the European MG4.
 */
internal object CarOrbitMesh {
    data class Point(val x: Float, val y: Float, val z: Float) {
        operator fun minus(other: Point) = Point(x - other.x, y - other.y, z - other.z)
        operator fun unaryMinus() = Point(-x, -y, -z)
        fun dot(other: Point) = x * other.x + y * other.y + z * other.z
        fun cross(other: Point) = Point(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)
        fun unit(): Point {
            val length = sqrt(dot(this))
            return Point(x / length, y / length, z / length)
        }
    }

    enum class Material {
        BODY, ROOF, GLASS, TRIM, SEAM, TYRE, RIM, HUB, BRAKE, CALIPER, HEADLIGHT, TAILLIGHT, REFLECTOR, BADGE,
    }

    data class Face(val points: IntArray, val normal: Point, val material: Material, val depthBias: Float)

    data class Mesh(val points: List<Point>, val faces: List<Face>)

    data class Style(val wheel: PaintShop.Wheel, val spoiler: Boolean, val blackSills: Boolean)

    private data class BodySection(val x: Float, val shoulder: Float, val width: Float)
    private data class CabinSection(val x: Float, val height: Float, val width: Float, val beltX: Float)

    private val up = Point(0f, 1f, 0f)
    private val front = Point(1f, 0f, 0f)
    private val axles = listOf(-1.3525f, 1.3525f)
    private const val WHEEL_CENTRE = .335f
    private const val TYRE_RADIUS = .335f
    private const val ARCH_RADIUS = .366f
    private const val SILL = .202f
    private const val REAR = -2.135f
    private const val NOSE = 2.152f

    private val body = listOf(
        BodySection(REAR, .936f, .751f),
        BodySection(-2.052f, 1.002f, .849f),
        BodySection(-1.91f, 1.034f, .894f),
        BodySection(-1.60f, 1.066f, .918f),
        BodySection(-1.23f, 1.062f, .912f),
        BodySection(-.80f, 1.044f, .892f),
        BodySection(-.29f, 1.024f, .883f),
        BodySection(.23f, 1.017f, .891f),
        BodySection(.70f, 1.015f, .895f),
        BodySection(1.13f, 1.008f, .907f),
        BodySection(1.46f, .97f, .918f),
        BodySection(1.67f, .936f, .902f),
        BodySection(1.87f, .853f, .865f),
        BodySection(2.04f, .77f, .801f),
        BodySection(NOSE, .712f, .68f),
    )

    private val cabin = listOf(
        CabinSection(-1.94f, 1.077f, .724f, -1.94f),
        CabinSection(-1.474f, 1.405f, .60f, -1.76f),
        CabinSection(-1.16f, 1.465f, .638f, -1.43f),
        CabinSection(-.314f, 1.478f, .668f, -.21f),
        CabinSection(.437f, 1.446f, .64f, .786f),
        CabinSection(.61f, 1.396f, .604f, 1.07f),
        CabinSection(1.12f, 1.055f, .754f, 1.12f),
    )

    fun build(style: Style): Mesh =
        Builder(style).apply {
            bodywork()
            greenhouse()
            details()
            if (style.spoiler) spoiler()
            for (axle in axles) for (side in listOf(-1f, 1f)) wheel(axle, side)
        }.build()

    private fun section(x: Float): BodySection {
        val index = body.indexOfFirst { it.x >= x }.coerceAtLeast(1)
        val a = body[index - 1]
        val b = body[index]
        val t = (x - a.x) / (b.x - a.x)
        return BodySection(x, mix(a.shoulder, b.shoulder, t), mix(a.width, b.width, t))
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun lowerEdge(x: Float): Float {
        val fromAxle = axles.minOf { abs(it - x) }
        return if (fromAxle >= ARCH_RADIUS) SILL
        else WHEEL_CENTRE + sqrt(ARCH_RADIUS * ARCH_RADIUS - fromAxle * fromAxle)
    }

    private class Builder(private val style: Style) {
        private val points = linkedMapOf<Point, Int>()
        private val faces = mutableListOf<Face>()

        fun build() = Mesh(points.keys.toList(), faces)

        private fun face(material: Material, outward: Point, vararg vertices: Point, depthBias: Float = 0f) {
            val first = vertices[0]
            val second = vertices[1] - first
            val normal = (2 until vertices.size).asSequence()
                .map { second.cross(vertices[it] - first) }
                .firstOrNull { it.dot(it) > 1e-10f }?.unit() ?: return
            faces += Face(
                IntArray(vertices.size) { i -> points.getOrPut(vertices[i]) { points.size } },
                if (normal.dot(outward) >= 0f) normal else -normal,
                material,
                depthBias,
            )
        }

        private fun deck(s: BodySection, side: Float) = Point(s.x, s.shoulder + .048f, side * s.width * .73f)
        private fun belt(s: BodySection, side: Float) = Point(s.x, s.shoulder + .018f, side * s.width * .93f)
        private fun shoulder(s: BodySection, side: Float) = Point(s.x, s.shoulder, side * s.width * .97f)
        private fun flank(s: BodySection, side: Float) = Point(s.x, s.shoulder - .115f, side * s.width)
        private fun lower(s: BodySection, side: Float): Point {
            val height = lowerEdge(s.x)
            // Pull in the sill below the shoulder but keep the arch flush with the fender.
            return Point(s.x, height, side * s.width * mix(.91f, .99f, (height - SILL) / .51f))
        }

        fun bodywork() {
            // Use more sections around the wheel openings so the low body can wrap around a round tyre.
            val cuts = body.map { it.x }.toMutableSet()
            cuts.addAll(cabin.map { it.beltX })
            for (axle in axles) {
                for (i in 0..14) cuts += axle + ARCH_RADIUS * cos((PI * i / 14).toFloat()) * .9999f
                cuts += axle - ARCH_RADIUS - .001f
                cuts += axle + ARCH_RADIUS + .001f
            }
            val sections = cuts.sorted().map(::section)
            for ((a, b) in sections.zipWithNext()) {
                fun crown(s: BodySection) = Point(s.x, s.shoulder + .056f, 0f)
                for (side in listOf(-1f, 1f)) {
                    val out = Point(0f, 0f, side)
                    if (a.x >= cabin.first().beltX && b.x <= cabin.last().beltX) {
                        face(Material.BODY, up, belt(a, side), shoulder(a, side), shoulder(b, side), belt(b, side))
                    } else {
                        face(Material.BODY, up, crown(a), deck(a, side), deck(b, side), crown(b))
                        face(Material.BODY, up, deck(a, side), shoulder(a, side), shoulder(b, side), deck(b, side))
                    }
                    face(Material.BODY, out, shoulder(a, side), flank(a, side), flank(b, side), shoulder(b, side))
                    val lowA = lower(a, side)
                    val lowB = lower(b, side)
                    fun crease(s: BodySection, low: Point): Point =
                        Point(s.x, maxOf(low.y + .034f, .51f + .065f * -s.x), s.width * .945f * side)
                    val creaseA = crease(a, lowA)
                    val creaseB = crease(b, lowB)
                    face(Material.BODY, out, flank(a, side), creaseA, creaseB, flank(b, side))
                    // The scalloped lower doors and the swept sill insert are characteristic of the MG4 side profile.
                    val sill = a.x >= -.98f && b.x <= .98f && style.blackSills
                    if (sill) {
                        fun rocker(low: Point) =
                            Point(low.x, low.y + .085f + .025f * -low.x, low.z + side * .019f)
                        face(Material.BODY, out, creaseA, rocker(lowA), rocker(lowB), creaseB)
                        face(Material.TRIM, out, rocker(lowA), lowA, lowB, rocker(lowB))
                    } else {
                        face(Material.BODY, out, creaseA, lowA, lowB, creaseB)
                    }
                    // Recess the wheel well and taper the rocker inward beneath the door.
                    face(Material.TRIM, -up, lower(a, side), Point(a.x, lowerEdge(a.x) - .025f, side * .69f),
                        Point(b.x, lowerEdge(b.x) - .025f, side * .69f), lower(b, side))
                }
            }
            for ((end, out) in listOf(body.first() to -front, body.last() to front)) {
                val lip = if (out.x > 0) .35f else .51f
                val lowerN = lower(end, -1f)
                val lowerP = lower(end, 1f)
                face(Material.BODY, out, Point(end.x, end.shoulder + .056f, 0f),
                    deck(end, -1f), shoulder(end, -1f), flank(end, -1f), Point(end.x, lip, lowerN.z),
                    Point(end.x, lip, lowerP.z), flank(end, 1f), shoulder(end, 1f), deck(end, 1f))
                face(Material.TRIM, out,
                    Point(end.x, lip, lowerN.z), lowerN, lowerP, Point(end.x, lip, lowerP.z))
            }
        }

        fun greenhouse() {
            for ((i, pair) in cabin.zipWithNext().withIndex()) {
                val (a, b) = pair
                fun top(s: CabinSection, side: Float) = Point(s.x, s.height, s.width * side)
                fun base(s: CabinSection, side: Float) = belt(section(s.beltX), side)
                val glass = i == 0 || i == cabin.lastIndex - 1
                val outward = when (i) {
                    0 -> Point(-1f, 1f, 0f)
                    cabin.lastIndex - 1 -> Point(1f, 1f, 0f)
                    else -> up
                }
                if (glass) {
                    val narrow = if (i == 0) a else b
                    val tall = if (i == 0) b else a
                    val bottom = Point(narrow.x, section(narrow.x).shoulder + .056f, 0f)
                    val ridge = Point(tall.x, tall.height + .025f, 0f)
                    for (side in listOf(-1f, 1f)) {
                        face(Material.GLASS, outward, bottom, base(narrow, side), top(tall, side), ridge)
                    }
                } else {
                    for (side in listOf(-1f, 1f)) {
                        face(Material.ROOF, up, Point(a.x, a.height + .026f, 0f), top(a, side),
                            top(b, side), Point(b.x, b.height + .026f, 0f))
                    }
                }
                for (side in listOf(-1f, 1f)) {
                    val out = Point(0f, 0f, side)
                    val lowA = base(a, side)
                    val lowB = base(b, side)
                    val highA = if (i == 0) lowA else top(a, side)
                    val highB = if (i == cabin.lastIndex - 1) lowB else top(b, side)
                    fun at(x: Float, y: Float): Point {
                        val bottom = Point(mix(lowA.x, lowB.x, x), mix(lowA.y, lowB.y, x), mix(lowA.z, lowB.z, x))
                        val top = Point(mix(highA.x, highB.x, x), mix(highA.y, highB.y, x), mix(highA.z, highB.z, x))
                        return Point(mix(bottom.x, top.x, y), mix(bottom.y, top.y, y), mix(bottom.z, top.z, y))
                    }
                    if (glass || i == cabin.lastIndex - 2) {
                        face(Material.ROOF, out, lowA, lowB, highB, highA)
                        continue
                    }
                    val start = if (i == 1) .38f else .035f
                    val end = if (i == 3) .96f else .98f
                    // Quarter glass, rear and front side windows share the black window surround.
                    face(Material.TRIM, out, lowA, lowB, at(1f, .09f), at(0f, .09f))
                    face(Material.GLASS, out, at(start, .09f), at(end, .09f), at(end, .94f), at(start, .94f))
                    face(if (i == 1) Material.ROOF else Material.TRIM, out,
                        at(0f, .09f), at(start, .09f), at(start, .94f), at(0f, .94f))
                    face(Material.TRIM, out, at(end, .09f), at(1f, .09f), at(1f, .94f), at(end, .94f))
                    face(Material.ROOF, out, at(0f, .94f), at(1f, .94f), highB, highA)
                }
            }
        }

        fun details() {
            for (side in listOf(-1f, 1f)) {
                fun p(x: Float, y: Float, z: Float) = Point(x, y, z * side)
                val out = Point(0f, 0f, side)
                fun fender(x: Float, across: Float): Point {
                    val s = section(x)
                    val inner = deck(s, side)
                    val outer = shoulder(s, side)
                    return Point(x, mix(inner.y, outer.y, across) + .008f, mix(inner.z, outer.z, across))
                }
                // Swept headlights across the hood edge, with three projector bowls in each dark housing.
                val lamp = Point(.7f, .5f, side)
                face(Material.TRIM, lamp, fender(2.14f, .04f), fender(1.63f, .94f), fender(1.84f, 1.07f),
                    fender(2.14f, .84f), depthBias = .15f)
                face(Material.HEADLIGHT, lamp, fender(2.139f, .20f), fender(1.669f, .939f),
                    fender(1.817f, .968f), fender(2.139f, .37f), depthBias = .17f)
                for (i in 0..2) {
                    val x = 1.86f + i * .081f
                    val across = .85f - i * .12f
                    face(Material.RIM, lamp, fender(x, across), fender(x + .048f, across - .025f),
                        fender(x + .056f, across + .12f), fender(x + .005f, across + .15f), depthBias = .18f)
                }

                // Triangular bumper outlets and the upright LED accents below the headlights.
                face(Material.TRIM, front, p(NOSE + .004f, .605f, .615f), p(NOSE + .004f, .45f, .504f),
                    p(NOSE + .004f, .280f, .574f), p(NOSE + .004f, .31f, .617f), depthBias = .59f)
                face(Material.HEADLIGHT, front, p(NOSE + .005f, .549f, .592f), p(NOSE + .005f, .472f, .543f),
                    p(NOSE + .005f, .454f, .548f), p(NOSE + .005f, .533f, .599f), depthBias = .60f)
                for (i in 0..2) {
                    val y = .323f + i * .032f
                    face(Material.HUB, front, p(NOSE + .006f, y, .567f - i * .014f),
                        p(NOSE + .006f, y, .611f), p(NOSE + .006f, y + .009f, .611f),
                        p(NOSE + .006f, y + .009f, .563f - i * .014f), depthBias = .61f)
                }
                // The taillight turns up on the quarter panel and folds into a full-width signature at the hatch.
                val rearCorner = Point(-.72f, .28f, side)
                face(Material.TRIM, rearCorner, p(REAR - .003f, .852f, .50f), p(-2.051f, .904f, .817f),
                    p(-1.877f, .969f, .883f), p(-1.981f, .888f, .882f),
                    p(REAR - .004f, .778f, .625f), depthBias = .31f)
                face(Material.TAILLIGHT, rearCorner, p(REAR - .005f, .836f, .50f), p(-2.052f, .876f, .823f),
                    p(-1.887f, .948f, .887f), p(-1.955f, .9f, .886f),
                    p(REAR - .006f, .802f, .624f), depthBias = .33f)
                face(Material.REFLECTOR, -front, p(REAR - .006f, .443f, .48f), p(REAR - .006f, .457f, .655f),
                    p(REAR - .006f, .429f, .654f), p(REAR - .006f, .421f, .49f), depthBias = .67f)

                // Charging flap behind the left rear door, using the same body surface as the door shut lines.
                if (side < 0) {
                    sideLine(-1.68f, .892f, -1.42f, .905f, side)
                    sideLine(-1.42f, .905f, -1.45f, .77f, side)
                    sideLine(-1.45f, .77f, -1.692f, .76f, side)
                    sideLine(-1.692f, .76f, -1.68f, .892f, side)
                }
                sideLine(-.235f, 1.024f, -.33f, .68f, side)
                sideLine(-.33f, .68f, -.38f, .325f, side)
                sideLine(.863f, 1.018f, .912f, .70f, side)
                sideLine(.912f, .70f, .831f, .336f, side)
                sideLine(-1.334f, 1.05f, -1.00f, .716f, side)
                sideLine(-1.00f, .716f, -.944f, .357f, side)
                sideLine(-.944f, .357f, .831f, .336f, side)

                val mirrorBase = p(.62f, 1.008f, .83f)
                val mirrorFront = p(.83f, 1.082f, .96f)
                val mirrorOut = p(.70f, 1.073f, 1.029f)
                val mirrorBack = p(.56f, 1.058f, 1.005f)
                val mirrorBottom = p(.67f, 1.011f, .994f)
                face(Material.BODY, up, mirrorBase, mirrorFront, mirrorOut, mirrorBack)
                face(Material.TRIM, out, mirrorFront, mirrorOut, mirrorBack, mirrorBottom)
                face(Material.HUB, -front, mirrorBase, mirrorBack, mirrorBottom)
                for (x in listOf(-.92f, .02f)) {
                    face(Material.SEAM, out, sidePoint(x, .936f, side), sidePoint(x + .145f, .934f, side),
                        sidePoint(x + .139f, .901f, side), sidePoint(x + .014f, .902f, side), depthBias = .13f)
                    face(Material.BODY, out, sidePoint(x + .02f, .929f, side), sidePoint(x + .13f, .927f, side),
                        sidePoint(x + .127f, .917f, side), sidePoint(x + .024f, .917f, side), depthBias = .14f)
                }
            }
            endPanel(false, .817f, .891f, .57f, .57f, Material.TRIM, .69f)
            endPanel(false, .828f, .854f, .54f, .54f, Material.TAILLIGHT, .71f)
            endPanel(false, .258f, .445f, .46f, .54f, Material.HUB, .70f)
            endPanel(true, .253f, .456f, .412f, .51f, Material.TRIM, .66f)
            for (i in 0..3) {
                val y = .269f + i * .032f
                endPanel(true, y, y + .009f, .414f + .012f * i, .422f + .012f * i, Material.HUB, .68f)
            }
            badge(true, .682f, .044f)
            badge(false, .738f, .048f)
            plate(true, .455f)
            plate(false, .568f)
        }

        private fun sidePoint(x: Float, y: Float, side: Float): Point {
            val s = section(x)
            val high = shoulder(s, side)
            val mid = flank(s, side)
            val low = lower(s, side)
            val creaseY = maxOf(low.y + .034f, .51f + .065f * -s.x)
            val crease = Point(x, creaseY, s.width * .945f * side)
            val (a, b) = if (y >= mid.y) mid to high else if (y >= crease.y) crease to mid else low to crease
            val t = ((y - a.y) / (b.y - a.y)).coerceIn(0f, 1f)
            return Point(x, y, mix(a.z, b.z, t) + side * .005f)
        }

        private fun sideLine(x1: Float, y1: Float, x2: Float, y2: Float, side: Float) {
            // Sample the shaped door skin so the shut lines follow it across the shoulder and lower crease.
            val steps = 1 + (abs(x2 - x1) * 18f + abs(y2 - y1) * 18f).toInt()
            val across = if (abs(x2 - x1) < abs(y2 - y1)) .004f else 0f
            val up = if (across == 0f) .005f else 0f
            for (i in 0 until steps) {
                val a = i.toFloat() / steps
                val b = (i + 1f) / steps
                val x0 = mix(x1, x2, a)
                val y0 = mix(y1, y2, a)
                val xNext = mix(x1, x2, b)
                val yNext = mix(y1, y2, b)
                face(Material.SEAM, Point(0f, 0f, side),
                    sidePoint(x0, y0, side), sidePoint(xNext, yNext, side),
                    sidePoint(xNext + across, yNext + up, side), sidePoint(x0 + across, y0 + up, side), depthBias = .22f)
            }
        }

        private fun endPanel(nose: Boolean, bottom: Float, top: Float, lower: Float, upper: Float,
                             material: Material, bias: Float) {
            val x = if (nose) NOSE + .007f else REAR - .007f
            face(material, if (nose) front else -front, Point(x, bottom, -lower), Point(x, top, -upper),
                Point(x, top, upper), Point(x, bottom, lower), depthBias = bias)
        }

        private fun badge(nose: Boolean, y: Float, radius: Float) {
            val x = if (nose) NOSE + .009f else REAR - .009f
            val out = if (nose) front else -front
            val rim = Array(8) { i ->
                val angle = (PI / 8 + PI * i / 4).toFloat()
                Point(x, y + sin(angle) * radius, cos(angle) * radius)
            }
            face(Material.BADGE, out, *rim, depthBias = .77f)
            face(Material.TRIM, out, *Array(8) { i -> Point(x, mix(y, rim[i].y, .78f), rim[i].z * .78f) },
                depthBias = .78f)
            lettering(nose, x, y, radius * .43f, "MG", .79f)
        }

        private fun plate(nose: Boolean, y: Float) {
            val x = if (nose) NOSE + .009f else REAR - .009f
            endPanel(nose, y - .056f, y + .056f, .206f, .206f, Material.TRIM, .74f)
            lettering(nose, x, y, .071f, "MG4", .79f)
        }

        private fun lettering(nose: Boolean, x: Float, y: Float, size: Float, text: String, bias: Float) {
            val out = if (nose) front else -front
            val direction = if (nose) -1f else 1f
            val letters = mapOf(
                'M' to listOf(listOf(0f to 0f, 0f to 1f, .50f to .49f, 1f to 1f, 1f to 0f)),
                'G' to listOf(listOf(1f to 1f, .22f to 1f, 0f to .78f, 0f to .22f, .22f to 0f,
                    1f to 0f, 1f to .48f, .55f to .48f)),
                '4' to listOf(listOf(.75f to 1f, 0f to .34f, 1f to .34f), listOf(.75f to 1f, .75f to 0f)),
            )
            text.forEachIndexed { index, letter ->
                fun point(p: Pair<Float, Float>) = Point(x, y + (p.second - .5f) * size,
                    direction * (index * 1.35f + p.first - ((text.length - 1) * 1.35f + 1f) * .5f) * size)
                for (path in letters.getValue(letter)) for ((p, q) in path.zipWithNext()) {
                    val a = point(p)
                    val b = point(q)
                    val edge = (b - a).unit().cross(out)
                    val width = size * .072f
                    fun offset(p: Point, w: Float) = Point(p.x, p.y + edge.y * w, p.z + edge.z * w)
                    face(Material.BADGE, out, offset(a, width), offset(b, width),
                        offset(b, -width), offset(a, -width), depthBias = bias)
                }
            }
        }

        fun spoiler() {
            for (side in listOf(-1f, 1f)) {
                fun p(x: Float, y: Float, z: Float) = Point(x, y, z * side)
                val inner = p(-1.43f, 1.432f, .148f)
                val tip = p(-1.841f, 1.434f, .217f)
                val outer = p(-1.792f, 1.397f, .658f)
                val root = p(-1.409f, 1.398f, .623f)
                fun low(point: Point) = Point(point.x + .028f, point.y - .043f, point.z)
                face(Material.ROOF, up, inner, tip, outer, root)
                face(Material.TRIM, -front, tip, low(tip), low(outer), outer)
                face(Material.TRIM, Point(0f, 0f, side), outer, low(outer), low(root), root)
                face(Material.TRIM, Point(0f, 0f, -side), inner, low(inner), low(tip), tip)
                face(Material.TRIM, -up, low(inner), low(root), low(outer), low(tip))
            }
        }

        fun wheel(x: Float, side: Float) {
            val out = Point(0f, 0f, side)
            val count = 40
            fun circle(i: Int, radius: Float, z: Float): Point {
                val angle = (2 * PI * (i % count) / count).toFloat()
                return Point(x + cos(angle) * radius, WHEEL_CENTRE + sin(angle) * radius, z * side)
            }
            val rimRadius = when (style.wheel) {
                PaintShop.Wheel.STEEL16 -> .215f
                PaintShop.Wheel.AERO17 -> .233f
                PaintShop.Wheel.LUX18, PaintShop.Wheel.XP18 -> .244f
            }
            val faceZ = .877f
            val discZ = .836f
            val rimInner = rimRadius - .012f
            for (i in 0 until count) {
                val j = i + 1
                val radial = circle(i, 1f, 0f) - Point(x, WHEEL_CENTRE, 0f)
                face(Material.TYRE, radial, circle(i, TYRE_RADIUS, .685f), circle(j, TYRE_RADIUS, .685f),
                    circle(j, TYRE_RADIUS, .838f), circle(i, TYRE_RADIUS, .838f))
                face(Material.TYRE, out, circle(i, TYRE_RADIUS, .838f), circle(j, TYRE_RADIUS, .838f),
                    circle(j, .317f, .872f), circle(i, .317f, .872f))
                face(Material.TYRE, out, circle(i, .317f, .872f), circle(j, .317f, .872f),
                    circle(j, rimRadius, faceZ), circle(i, rimRadius, faceZ))
                face(Material.RIM, out, circle(i, rimRadius, faceZ), circle(j, rimRadius, faceZ),
                    circle(j, rimInner, faceZ), circle(i, rimInner, faceZ))
                face(Material.HUB, out, circle(i, rimInner, faceZ), circle(j, rimInner, faceZ),
                    circle(j, rimInner - .012f, discZ), circle(i, rimInner - .012f, discZ))
                face(Material.BRAKE, out, circle(i, rimInner - .012f, discZ), circle(j, rimInner - .012f, discZ),
                    circle(j, .079f, discZ), circle(i, .079f, discZ))
                if (i % 8 == 0) {
                    fun spoke(k: Int, material: Material, inner: Int, outer: Int, z: Float) {
                        face(material, out, circle(i + inner, .062f, z), circle(i + k, rimInner, z),
                            circle(i + k + outer, rimInner, z), circle(i + inner + 2, .068f, z - .003f))
                    }
                    when (style.wheel) {
                        PaintShop.Wheel.STEEL16 -> spoke(0, Material.HUB, 0, 5, faceZ + .003f)
                        PaintShop.Wheel.AERO17 -> {
                            spoke(0, Material.HUB, 0, 5, faceZ + .003f)
                            spoke(1, Material.RIM, 0, 2, faceZ + .008f)
                        }
                        PaintShop.Wheel.LUX18, PaintShop.Wheel.XP18 -> {
                            spoke(0, Material.RIM, 1, 1, faceZ + .006f)
                            spoke(3, Material.RIM, 2, 1, faceZ + .006f)
                        }
                    }
                }
            }
            if (style.wheel != PaintShop.Wheel.AERO17) {
                face(if (style.wheel == PaintShop.Wheel.XP18) Material.CALIPER else Material.HUB, out,
                    circle(2, rimInner - .019f, discZ + .011f), circle(7, rimInner - .019f, discZ + .011f),
                    circle(8, rimInner - .065f, discZ + .011f), circle(1, rimInner - .065f, discZ + .011f))
            }
            face(Material.RIM, out, *Array(20) { circle(it * 2, .069f, faceZ + .012f) })
            face(Material.HUB, out, *Array(10) { circle(it * 4, .041f, faceZ + .014f) })
            for (i in 0 until 5) {
                val a = ((i / 5f) * 2f * PI).toFloat()
                val centreX = x + cos(a) * .052f
                val centreY = WHEEL_CENTRE + sin(a) * .052f
                face(Material.HUB, out, *Array(6) { k ->
                    val angle = (PI * k / 3).toFloat()
                    Point(centreX + .006f * cos(angle), centreY + .006f * sin(angle), (faceZ + .015f) * side)
                })
            }
        }
    }
}
