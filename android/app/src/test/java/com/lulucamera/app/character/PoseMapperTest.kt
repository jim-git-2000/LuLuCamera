package com.lulucamera.app.character

import com.lulucamera.app.model.Joint
import com.lulucamera.app.model.Keypoint
import com.lulucamera.app.model.PersonPose
import com.lulucamera.app.model.PointN
import com.lulucamera.app.model.RectN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseMapperTest {
    private fun point(x: Float, y: Float) = Keypoint(PointN(x, y), 1f, 1f)
    private val selfie = RectN(.1f, .10f, .90f, 1f)
    private val head = mapOf(
        Joint.NOSE to point(.50f, .25f),
        Joint.LEFT_EAR to point(.41f, .25f), Joint.RIGHT_EAR to point(.59f, .25f),
        Joint.LEFT_SHOULDER to point(.26f, .47f), Joint.RIGHT_SHOULDER to point(.74f, .47f),
    )
    private val body = mapOf(
        Joint.NOSE to point(.50f, .16f),
        Joint.LEFT_SHOULDER to point(.40f, .27f), Joint.RIGHT_SHOULDER to point(.60f, .27f),
        Joint.LEFT_HIP to point(.43f, .56f), Joint.RIGHT_HIP to point(.57f, .56f),
        Joint.LEFT_KNEE to point(.44f, .75f), Joint.RIGHT_KNEE to point(.56f, .75f),
        Joint.LEFT_ANKLE to point(.44f, .93f), Joint.RIGHT_ANKLE to point(.56f, .93f),
    )
    private fun map(points: Map<Joint, Keypoint>, bounds: RectN = selfie, aspect: Float = .8f) =
        requireNotNull(PoseMapper().map(1, PersonPose(points), bounds, aspect))

    @Test fun rejectsIsolatedPointWithoutMask() {
        assertNull(PoseMapper().map(1, PersonPose(mapOf(Joint.NOSE to point(.5f, .2f)))))
    }

    @Test fun noMaskUsesTorsoAndVisibleAnkles() {
        val mapper = PoseMapper()
        val full = requireNotNull(mapper.map(1, PersonPose(body)))
        assertEquals(1f, full.visibleFraction, .001f)
        val half = requireNotNull(mapper.map(1, PersonPose(head)))
        assertTrue(half.top + half.scale > 1f)
    }

    @Test fun fullBodyKeepsSolesOnGroundAndDoesNotRotateOnMirror() {
        val pose = map(body, RectN(.3f, .07f, .7f, .96f))
        assertTrue(pose.grounded)
        assertEquals(.96f, pose.top + pose.scale, .001f)
        val flipped = map(body.mapValues { (_, p) -> point(1 - p.point.x, p.point.y) })
        assertEquals(0f, flipped.bodyTiltDegrees, .001f)
    }

    @Test fun shoulderOnlySelfieHasNoVisibleLegsEvenWithPredictedLowerJoints() {
        val pose = map(head + mapOf(Joint.LEFT_ANKLE to point(.2f, 2f),
            Joint.RIGHT_HIP to point(.6f, 1.25f),
            Joint.RIGHT_ANKLE to Keypoint(PointN(.4f, .9f), .1f, .1f)))
        assertTrue(pose.visibleFraction in .60f..0.775f)
        assertTrue(pose.top + .89f * pose.scale > 1.08f)
        assertEquals(.5f, pose.centerX, .001f)
    }

    @Test fun maskOnlyFallbackDistinguishesBottomEdgeFromDistantPerson() {
        val mask = map(emptyMap())
        assertEquals(.69f, mask.visibleFraction, .001f)
        assertEquals(.10f, mask.top, .001f)
        assertEquals(1f, map(emptyMap(), RectN(.2f, .5f, .4f, .8f)).visibleFraction, .001f)
    }

    @Test fun closerPortraitShowsLessOfTheCharacter() {
        val close = map(head + mapOf(Joint.LEFT_SHOULDER to point(.1f, .86f),
            Joint.RIGHT_SHOULDER to point(.9f, .86f)))
        val waist = map(head)
        val thigh = map(head + (Joint.LEFT_HIP to point(.28f, .88f)))
        val knee = map(body - Joint.LEFT_ANKLE - Joint.RIGHT_ANKLE)
        assertTrue(close.visibleFraction < waist.visibleFraction)
        assertTrue(waist.visibleFraction < thigh.visibleFraction)
        assertTrue(thigh.visibleFraction < knee.visibleFraction)
        assertTrue(knee.visibleFraction < 1f)
    }

    @Test fun raisedHandDoesNotMoveHeadOrChangeSize() {
        val lifted = map(head + mapOf(Joint.LEFT_ELBOW to point(.1f, .33f),
            Joint.LEFT_WRIST to point(.16f, .01f)), selfie.copy(top = 0f))
        assertTrue(lifted.top in .06f..0.12f)
        assertTrue(lifted.left.armDegrees in 90f..128f)
        assertEquals(0f, lifted.right.armDegrees, .001f)
        assertEquals(.5f, lifted.centerX, .001f)
    }

    @Test fun mirroringSwapsWavingArmAndHeadTilt() {
        val points = head + mapOf(Joint.LEFT_WRIST to point(.1f, .19f),
            Joint.LEFT_ELBOW to point(.04f, .5f), Joint.RIGHT_EAR to point(.6f, .31f))
        val normal = map(points)
        val mirror = map(points.mapValues { (_, p) -> point(1 - p.point.x, p.point.y) })
        assertTrue(normal.left.armDegrees >= 90f && normal.headTiltDegrees > 5f)
        assertEquals(-normal.left.armDegrees, mirror.right.armDegrees, .001f)
        assertTrue(normal.left.elbowBend > 25f)
        assertEquals(-normal.left.elbowBend, mirror.right.elbowBend, .001f)
        assertEquals(-normal.headTiltDegrees, mirror.headTiltDegrees, .001f)
        assertEquals(0f, mirror.left.armDegrees, .001f)
    }

    @Test fun portraitAndLandscapeUsePhysicalSlope() {
        val slanted = head + (Joint.RIGHT_SHOULDER to point(.74f, .51f))
        assertTrue(map(slanted, aspect = .5f).bodyTiltDegrees > map(slanted, aspect = 1.5f).bodyTiltDegrees)
    }

    @Test fun stepLiftsOnlyOneFootAndLimitsSpread() {
        val pose = map(body + (Joint.LEFT_ANKLE to point(.05f, .68f)))
        assertTrue(pose.left.footLift in .25f..0.55f)
        assertTrue(pose.left.legDegrees in 10f..22f)
        assertEquals(0f, pose.right.footLift, .001f)
    }

    @Test fun smoothingCannotBringFeetBackIntoHalfBodyView() {
        val mapper = PoseMapper(.25f)
        mapper.map(2, PersonPose(body), selfie)
        val half = requireNotNull(mapper.map(2, PersonPose(head), selfie))
        assertEquals(map(head, aspect = 1f).visibleFraction, half.visibleFraction, .001f)
        val wave = head + (Joint.LEFT_WRIST to point(.1f, .01f))
        val first = requireNotNull(mapper.map(2, PersonPose(wave), selfie))
        assertTrue(first.left.armDegrees in 1f..40f)
        mapper.retain(emptySet())
        val reset = requireNotNull(mapper.map(2, PersonPose(wave), selfie))
        assertTrue(reset.left.armDegrees > 90f)
    }
}
