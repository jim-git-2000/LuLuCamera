package com.lulucamera.app.character

import com.lulucamera.app.model.Joint
import com.lulucamera.app.model.PersonPose
import com.lulucamera.app.model.PointN
import com.lulucamera.app.model.RectN
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** 以画面左右区分肢体，镜像和转身时跟随实际投影。角度从向下的自然站姿起算。 */
data class SidePose(
    val armDegrees: Float = 0f,
    val legDegrees: Float = 0f,
    val footLift: Float = 0f,
    val elbowBend: Float = 0f,
)

data class CharacterPose(
    val centerX: Float,
    val top: Float,
    val bottom: Float,
    /** 角色从头顶到取景下沿的比例。完整身高可延伸到画外。 */
    val visibleFraction: Float,
    val widthFactor: Float,
    val bodyTiltDegrees: Float,
    val headTiltDegrees: Float,
    val headOffset: Float,
    val left: SidePose,
    val right: SidePose,
    val grounded: Boolean,
) {
    val scale get() = (bottom - top) / visibleFraction
}

class PoseMapper(private val smoothing: Float = .4f) {
    private val previous = mutableMapOf<Long, CharacterPose>()

    fun map(trackId: Long, pose: PersonPose, visible: RectN? = null, aspect: Float = 1f): CharacterPose? {
        require(aspect.isFinite() && aspect > 0f)
        val bounds = visible?.takeIf { it.height >= .08f && it.width > 0f }
        val joints = Landmarks(pose, aspect)
        val raw = joints.resolve(bounds) ?: return null
        val mapped = previous[trackId]?.let { smooth(it, raw) } ?: raw
        previous[trackId] = mapped
        return mapped
    }

    fun retain(ids: Set<Long>) { previous.keys.retainAll(ids) }
    fun remove(trackId: Long) { previous.remove(trackId) }

    private class Landmarks(private val pose: PersonPose, val aspect: Float) {
        // MediaPipe 会外推画面之外的髋、膝和踝。外推点不能当作已入镜的关节。
        private fun point(joint: Joint) = pose.reliablePoint(joint)
            ?.takeIf { it.x in 0f..1f && it.y in 0f..1f }

        private val ls = point(Joint.LEFT_SHOULDER)
        private val rs = point(Joint.RIGHT_SHOULDER)
        private val lh = point(Joint.LEFT_HIP)
        private val rh = point(Joint.RIGHT_HIP)
        private val la = point(Joint.LEFT_ANKLE)
        private val ra = point(Joint.RIGHT_ANKLE)
        private val le = point(Joint.LEFT_EAR)
        private val re = point(Joint.RIGHT_EAR)
        private val nose = point(Joint.NOSE)
        private val face = midpoint(le, re) ?: nose
        private val shoulders = midpoint(ls, rs)
        private val hips = midpoint(lh, rh)
        private val shoulderWidth = if (ls != null && rs != null) distance(ls, rs) else 0f
        private val knee = point(Joint.LEFT_KNEE) ?: point(Joint.RIGHT_KNEE)

        fun resolve(bounds: RectN?): CharacterPose? {
            val shoulder = shoulders ?: ls ?: rs
            val hip = hips ?: lh ?: rh
            val ankle = la ?: ra
            if (bounds == null && (shoulders == null || (hip == null && face == null))) return null

            val headToShoulder = if (face != null && shoulder != null)
                maxOf(0f, shoulder.y - face.y) else 0f
            val estimatedTop = face?.let { it.y - maxOf(headToShoulder * .76f, shoulderWidth * .36f) }
            var top = bounds?.top ?: estimatedTop ?: (requireNotNull(shoulder).y - shoulderWidth)
            // 手高过头时，不能把手尖当成头顶来缩放整个角色。
            if (estimatedTop != null && shoulder != null) {
                val raised = listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST, Joint.LEFT_ELBOW, Joint.RIGHT_ELBOW)
                    .any { (point(it)?.y ?: 2f) < estimatedTop + .025f }
                if (raised) top = maxOf(top, estimatedTop)
                if (top < .025f) top = minOf(top, estimatedTop.coerceAtLeast(-.18f))
            }
            val bottom = bounds?.bottom ?: ankle?.let { (it.y + shoulderWidth * .2f).coerceAtMost(1f) } ?: 1f
            if (bottom - top < .06f) return null
            val fraction = framing(top, bottom, shoulder, hip, ankle)
            val center = shoulders?.x ?: face?.x ?: hips?.x ?: requireNotNull(bounds).center.x
            val lean = if (hips != null && shoulders != null && hips.y > shoulders.y + .06f)
                degrees((shoulders.x - hips.x) * aspect, hips.y - shoulders.y) else null
            val shoulderTilt = slope(ls, rs)
            val tilt = deadZone(if (lean == null) shoulderTilt else lean * .65f + shoulderTilt * .35f, 2f)
                .coerceIn(-14f, 14f)
            val headTilt = if (le != null && re != null)
                deadZone(slope(le, re) - tilt, 2f).coerceIn(-18f, 18f) else 0f
            val offset = if (face != null && shoulders != null)
                ((face.x - shoulders.x) * aspect / shoulderWidth.coerceAtLeast(.05f) * .32f)
                    .coerceIn(-.06f, .06f) else 0f
            // 用肩宽与头肩高度之比微调体型，限制侧身和透视导致的压扁。
            val shape = if (shoulderWidth > .04f && shoulder != null && shoulder.y > top + .06f) {
                val ratio = shoulderWidth / (shoulder.y - top)
                (1f + (ratio - 1f) * .17f).coerceIn(.9f, 1.075f)
            } else 1f
            val first = side(ls, lh, la, ra, Joint.LEFT_ELBOW, Joint.LEFT_WRIST, Joint.LEFT_KNEE)
            val second = side(rs, rh, ra, la, Joint.RIGHT_ELBOW, Joint.RIGHT_WRIST, Joint.RIGHT_KNEE)
            val leftOnLeft = when {
                ls != null && rs != null -> ls.x <= rs.x
                lh != null && rh != null -> lh.x <= rh.x
                ls != null -> ls.x <= center
                else -> (rs?.x ?: 0f) >= center
            }
            return CharacterPose(center, top, bottom, fraction, shape, tilt, headTilt, offset,
                if (leftOnLeft) first else second, if (leftOnLeft) second else first,
                fraction == 1f && la != null && ra != null && bottom < .99f)
        }

        private fun framing(top: Float, bottom: Float, shoulder: PointN?, hip: PointN?, ankle: PointN?): Float {
            if (ankle != null) return 1f
            // 轮廓在画面内完整结束时，远处小人物的关节漏检不应使其突然放大。
            if (bottom < .95f && (shoulder == null || hip != null || bottom - top < .38f ||
                    (shoulder.y - top) < (bottom - top) * .31f)) return 1f
            if (knee != null && hip != null && knee.y > hip.y) {
                val calf = (bottom - knee.y) / (knee.y - hip.y).coerceAtLeast(.06f)
                return (.89f + .1f * calf).coerceIn(.89f, .98f)
            }
            if (shoulder == null) return if (face != null) .56f else .69f
            if (hip != null && hip.y > shoulder.y + .06f) {
                val thigh = (bottom - hip.y) / (hip.y - shoulder.y)
                return (.785f + .125f * thigh).coerceIn(.785f, .885f)
            }
            // 噜噜下巴约在 55%，腰带约在 73%。根据可见胸腹长度连续取景。
            val torso = maxOf((shoulder.y - top) * 1.37f, shoulderWidth * 1.18f, .08f)
            return (.555f + .23f * (bottom - shoulder.y) / torso).coerceIn(.55f, .775f)
        }

        private fun side(
            shoulder: PointN?, hip: PointN?, ankle: PointN?, otherAnkle: PointN?,
            elbowId: Joint, wristId: Joint, kneeId: Joint,
        ): SidePose {
            val elbow = point(elbowId)
            val wrist = point(wristId)
            var bend = 0f
            val arm = if (shoulder != null && (elbow != null || wrist != null)) {
                val target = when {
                    elbow == null -> requireNotNull(wrist)
                    wrist == null -> elbow
                    else -> PointN(.38f * elbow.x + .62f * wrist.x, .38f * elbow.y + .62f * wrist.y)
                }
                val direction = when {
                    shoulders != null -> if (shoulder.x < shoulders.x) 1f else -1f
                    else -> if (shoulder.x < (face?.x ?: .5f)) 1f else -1f
                }
                val dx = (shoulder.x - target.x) * aspect * direction
                val dy = target.y - shoulder.y
                // 腕抬过肩膀时短臂向外举起。自然垂臂保留原素材的弧度。
                val raised = if (wrist == null) 0f else
                    ((shoulder.y - wrist.y) / shoulderWidth.coerceAtLeast(.08f)).coerceIn(0f, 1f)
                val angle = if (dy < 0 || (raised > 0 && elbow != null &&
                        elbow.y < shoulder.y + shoulderWidth * .50f)) {
                    maxOf(90f + 62f * raised, degrees(dx.coerceAtLeast(.01f), dy))
                } else degrees(dx, dy)
                // 掌心高过肘部且上臂向外伸时，让前臂向上弯，直臂上举时不额外弯曲。
                if (wrist != null && elbow != null && wrist.y < elbow.y && raised > 0f) {
                    val upper = degrees((shoulder.x - elbow.x) * aspect * direction, elbow.y - shoulder.y)
                    val lower = degrees(abs(wrist.x - elbow.x) * aspect, wrist.y - elbow.y)
                    if (upper > 15f) {
                        bend = (lower - upper).coerceIn(0f, 58f) * (raised * 5f).coerceAtMost(1f) * direction
                    }
                }
                if (hypot(dx, dy) < .015f) 0f else
                    (angle - 18f - abs(bend) * .13f).coerceIn(0f, 128f) * direction
            } else 0f
            val foot = ankle ?: point(kneeId)
            val leg = if (hip != null && foot != null && foot.y > hip.y)
                deadZone(degrees((hip.x - foot.x) * aspect, foot.y - hip.y), 6f).coerceIn(-22f, 22f)
                else 0f
            val lift = if (hip != null && ankle != null && otherAnkle != null)
                ((otherAnkle.y - ankle.y) / (otherAnkle.y - hip.y).coerceAtLeast(.08f) - .045f)
                    .coerceIn(0f, .55f) else 0f
            return SidePose(arm, leg, lift, bend)
        }

        private fun midpoint(a: PointN?, b: PointN?) = if (a == null || b == null) null
            else PointN((a.x + b.x) / 2f, (a.y + b.y) / 2f)
        private fun distance(a: PointN, b: PointN) = hypot((a.x - b.x) * aspect, a.y - b.y)
        private fun degrees(y: Float, x: Float) = atan2(y, x) * 180f / PI.toFloat()
        private fun slope(a: PointN?, b: PointN?): Float {
            if (a == null || b == null || abs((a.x - b.x) * aspect) < .025f) return 0f
            return if (a.x < b.x) degrees(b.y - a.y, (b.x - a.x) * aspect)
                else degrees(a.y - b.y, (a.x - b.x) * aspect)
        }
        private fun deadZone(value: Float, size: Float) = value - value.coerceIn(-size, size)
    }

    private fun smooth(old: CharacterPose, new: CharacterPose): CharacterPose {
        // 构图跨过全身/半身边界时立即切换，防止走近相机后脚还留在画面中。
        if ((old.visibleFraction == 1f) != (new.visibleFraction == 1f) ||
            abs(old.centerX - new.centerX) > .2f) return new
        fun mix(a: Float, b: Float) = a + (b - a) * smoothing
        fun side(a: SidePose, b: SidePose) = SidePose(mix(a.armDegrees, b.armDegrees),
            mix(a.legDegrees, b.legDegrees), mix(a.footLift, b.footLift), mix(a.elbowBend, b.elbowBend))
        return new.copy(centerX = mix(old.centerX, new.centerX),
            top = mix(old.top, new.top), bottom = mix(old.bottom, new.bottom),
            visibleFraction = mix(old.visibleFraction, new.visibleFraction),
            widthFactor = mix(old.widthFactor, new.widthFactor),
            bodyTiltDegrees = mix(old.bodyTiltDegrees, new.bodyTiltDegrees),
            headTiltDegrees = mix(old.headTiltDegrees, new.headTiltDegrees),
            headOffset = mix(old.headOffset, new.headOffset),
            left = side(old.left, new.left), right = side(old.right, new.right))
    }
}
