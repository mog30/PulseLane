package com.mog30.pulselane.engine.layout

import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mutable, Zero-GC 2D vector for engine layout, projection, and hit-testing hot paths.
 */
class MutableVec2(
    var x: Double = 0.0,
    var y: Double = 0.0,
) {
    fun set(x: Double, y: Double): MutableVec2 {
        this.x = x
        this.y = y
        return this
    }

    fun setFrom(other: MutableVec2): MutableVec2 {
        this.x = other.x
        this.y = other.y
        return this
    }

    fun addInPlace(dx: Double, dy: Double): MutableVec2 {
        x += dx
        y += dy
        return this
    }

    fun addInPlace(other: MutableVec2): MutableVec2 {
        x += other.x
        y += other.y
        return this
    }

    fun subInPlace(other: MutableVec2): MutableVec2 {
        x -= other.x
        y -= other.y
        return this
    }

    fun scaleInPlace(s: Double): MutableVec2 {
        x *= s
        y *= s
        return this
    }

    fun rotateInPlace(angleRad: Double): MutableVec2 {
        if (angleRad == 0.0) return this
        val cs = cos(angleRad)
        val sn = sin(angleRad)
        val nx = x * cs - y * sn
        val ny = x * sn + y * cs
        x = nx
        y = ny
        return this
    }

    fun rotateInPlace(cs: Double, sn: Double): MutableVec2 {
        val nx = x * cs - y * sn
        val ny = x * sn + y * cs
        x = nx
        y = ny
        return this
    }

    /**
     * Rotates vector +90 degrees counter-clockwise: `(x, y) -> (-y, x)`.
     * Matches `sonolus.script.vec.Vec2.orthogonal()`.
     */
    fun orthogonalInPlace(): MutableVec2 {
        val nx = -y
        val ny = x
        x = nx
        y = ny
        return this
    }

    fun magnitudeSquared(): Double = x * x + y * y

    fun magnitude(): Double = sqrt(x * x + y * y)

    fun normalizeOrZeroInPlace(): MutableVec2 {
        val mag = sqrt(x * x + y * y)
        if (mag > 0.0) {
            x /= mag
            y /= mag
        } else {
            x = 0.0
            y = 0.0
        }
        return this
    }

    fun dot(other: MutableVec2): Double = x * other.x + y * other.y
}

/**
 * Mutable, Zero-GC quadrilateral defined by four screen-space corners (`bl`, `br`, `tl`, `tr`).
 */
class MutableQuad(
    val bl: MutableVec2 = MutableVec2(),
    val br: MutableVec2 = MutableVec2(),
    val tl: MutableVec2 = MutableVec2(),
    val tr: MutableVec2 = MutableVec2(),
) {
    fun set(
        blX: Double,
        blY: Double,
        brX: Double,
        brY: Double,
        tlX: Double,
        tlY: Double,
        trX: Double,
        trY: Double,
    ): MutableQuad {
        bl.set(blX, blY)
        br.set(brX, brY)
        tl.set(tlX, tlY)
        tr.set(trX, trY)
        return this
    }

    fun setFrom(other: MutableQuad): MutableQuad {
        bl.setFrom(other.bl)
        br.setFrom(other.br)
        tl.setFrom(other.tl)
        tr.setFrom(other.tr)
        return this
    }

    fun translateInPlace(dx: Double, dy: Double): MutableQuad {
        bl.addInPlace(dx, dy)
        br.addInPlace(dx, dy)
        tl.addInPlace(dx, dy)
        tr.addInPlace(dx, dy)
        return this
    }

    fun rotateInPlace(angleRad: Double): MutableQuad {
        if (angleRad == 0.0) return this
        val cs = cos(angleRad)
        val sn = sin(angleRad)
        bl.rotateInPlace(cs, sn)
        br.rotateInPlace(cs, sn)
        tl.rotateInPlace(cs, sn)
        tr.rotateInPlace(cs, sn)
        return this
    }

    /**
     * Checks whether `(px, py)` lies inside or on the boundary of this convex quad
     * with perimeter `bl -> br -> tr -> tl -> bl` (winding-order independent).
     */
    fun containsPoint(px: Double, py: Double): Boolean {
        val c0 = cross(bl.x, bl.y, br.x, br.y, px, py)
        val c1 = cross(br.x, br.y, tr.x, tr.y, px, py)
        val c2 = cross(tr.x, tr.y, tl.x, tl.y, px, py)
        val c3 = cross(tl.x, tl.y, bl.x, bl.y, px, py)
        val hasNeg = c0 < -EPS || c1 < -EPS || c2 < -EPS || c3 < -EPS
        val hasPos = c0 > EPS || c1 > EPS || c2 > EPS || c3 > EPS
        return !(hasNeg && hasPos)
    }

    companion object {
        private const val EPS = 1e-9

        private fun cross(ax: Double, ay: Double, bx: Double, by: Double, px: Double, py: Double): Double =
            (bx - ax) * (py - ay) - (by - ay) * (px - ax)
    }
}

/**
 * Preallocated note/stage hitbox with target judgment line segment `[targetL, targetR]`
 * and expanded touch-detection quad [bounds].
 */
class MutableHitbox(
    val targetL: MutableVec2 = MutableVec2(),
    val targetR: MutableVec2 = MutableVec2(),
    val bounds: MutableQuad = MutableQuad(),
) {
    fun containsPoint(px: Double, py: Double): Boolean = bounds.containsPoint(px, py)

    /**
     * Negative Euclidean distance from `(px, py)` to segment `[targetL, targetR]`.
     * Matches `segment_closeness_score` in `sekai/lib/layout.py` (higher = closer).
     */
    fun closenessScore(px: Double, py: Double): Double {
        val dx = targetR.x - targetL.x
        val dy = targetR.y - targetL.y
        val lenSq = dx * dx + dy * dy
        if (lenSq == 0.0) {
            val ex = px - targetL.x
            val ey = py - targetL.y
            return -sqrt(ex * ex + ey * ey)
        }
        val t = MathUtils.clamp(((px - targetL.x) * dx + (py - targetL.y) * dy) / lenSq, 0.0, 1.0)
        val ex = px - (targetL.x + dx * t)
        val ey = py - (targetL.y + dy * t)
        return -sqrt(ex * ex + ey * ey)
    }
}

/**
 * 2D affine stage screen transform (`2x3` matrix + `elevation`), Zero-GC port of
 * `StageScreenTransform` in `sekai/lib/layout.py`.
 */
class StageScreenTransform(
    var a00: Double = 1.0,
    var a01: Double = 0.0,
    var a02: Double = 0.0,
    var a10: Double = 0.0,
    var a11: Double = 1.0,
    var a12: Double = 0.0,
    var elevation: Double = 0.0,
) {
    fun setIdentity(): StageScreenTransform {
        a00 = 1.0
        a01 = 0.0
        a02 = 0.0
        a10 = 0.0
        a11 = 1.0
        a12 = 0.0
        elevation = 0.0
        return this
    }

    fun set(
        a00: Double,
        a01: Double,
        a02: Double,
        a10: Double,
        a11: Double,
        a12: Double,
        elevation: Double,
    ): StageScreenTransform {
        this.a00 = a00
        this.a01 = a01
        this.a02 = a02
        this.a10 = a10
        this.a11 = a11
        this.a12 = a12
        this.elevation = elevation
        return this
    }

    fun setFrom(other: StageScreenTransform): StageScreenTransform = set(
        other.a00,
        other.a01,
        other.a02,
        other.a10,
        other.a11,
        other.a12,
        other.elevation,
    )

    fun isIdentity(): Boolean =
        a00 == 1.0 && a01 == 0.0 && a02 == 0.0 &&
            a10 == 0.0 && a11 == 1.0 && a12 == 0.0 &&
            elevation == 0.0

    fun determinant(): Double = a00 * a11 - a01 * a10

    fun apply(x: Double, y: Double, out: MutableVec2): MutableVec2 =
        out.set(a00 * x + a01 * y + a02, a10 * x + a11 * y + a12)

    fun applyInPlace(v: MutableVec2): MutableVec2 {
        val nx = a00 * v.x + a01 * v.y + a02
        val ny = a10 * v.x + a11 * v.y + a12
        return v.set(nx, ny)
    }

    /**
     * Inverts the affine mapping, falling back to a rank-one pseudoinverse when
     * elevation has flattened the stage to a line (`|det| < 1e-8`).
     */
    fun applyInverse(x: Double, y: Double, out: MutableVec2): MutableVec2 {
        val det = a00 * a11 - a01 * a10
        val dx = x - a02
        val dy = y - a12
        if (abs(det) < 1e-8) {
            val norm = a00 * a00 + a01 * a01 + a10 * a10 + a11 * a11
            if (norm >= 1e-8) {
                return out.set((a00 * dx + a10 * dy) / norm, (a01 * dx + a11 * dy) / norm)
            }
            return out.set(0.0, 0.0)
        }
        return out.set((a11 * dx - a01 * dy) / det, (a00 * dy - a10 * dx) / det)
    }

    fun transformQuadInPlace(q: MutableQuad): MutableQuad {
        applyInPlace(q.bl)
        applyInPlace(q.br)
        applyInPlace(q.tl)
        applyInPlace(q.tr)
        return q
    }

    companion object {
        val IDENTITY = StageScreenTransform()
    }
}

/**
 * Blendable components of a dynamic stage transform before composition into [StageScreenTransform].
 * Exact Zero-GC port of `StageTransform` in `sekai/lib/layout.py`.
 */
class MutableStageTransform(
    var sr: Double = 0.0,
    var px: Double = 0.0,
    var py: Double = 0.0,
    var tx: Double = 0.0,
    var ty: Double = 0.0,
    val projection: StageScreenTransform = StageScreenTransform(),
) {
    fun setIdentity(): MutableStageTransform {
        sr = 0.0
        px = 0.0
        py = 0.0
        tx = 0.0
        ty = 0.0
        projection.setIdentity()
        return this
    }

    fun isIdentity(): Boolean =
        sr == 0.0 && tx == 0.0 && ty == 0.0 && projection.elevation == 0.0

    fun toScreenTransform(out: StageScreenTransform): StageScreenTransform {
        val cs = cos(sr)
        val sn = sin(sr)
        val p = projection
        return out.set(
            a00 = cs * p.a00 + sn * p.a10,
            a01 = cs * p.a01 + sn * p.a11,
            a02 = cs * p.a02 + sn * p.a12 + px * (1.0 - cs) - sn * py + tx,
            a10 = -sn * p.a00 + cs * p.a10,
            a11 = -sn * p.a01 + cs * p.a11,
            a12 = -sn * p.a02 + cs * p.a12 + py * (1.0 - cs) + sn * px + ty,
            elevation = p.elevation,
        )
    }
}
