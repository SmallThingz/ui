package smallthingz.ui.animation

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class FixedColorTargetsTest {
    @Test fun primitiveTargetChecksMatchExactTupleBeforeDuringAndAfterTransition(){
        val random=Random(613)
        repeat(64){
            for(size in 1..3){
                val initial=IntArray(size){random.nextInt()}
                val next=IntArray(size){random.nextInt()}
                val state=ColorTransition(initial)
                fun matches(values:IntArray):Boolean=when(values.size){
                    1->state.hasTarget(values[0])
                    2->state.hasTarget(values[0],values[1])
                    else->state.hasTarget(values[0],values[1],values[2])
                }
                fun check(values:IntArray)=assertEquals(state.hasTarget(values),matches(values))
                check(initial);check(next)
                state.retarget(next,0)
                check(initial);check(next)
                state.frame(ColorTransition.DURATION_NANOS/2)
                check(initial);check(next)
                state.snapToTarget()
                check(initial);check(next)
            }
        }
    }
    @Test fun wrongArityRejectsWithoutChangingRunningTarget(){
        val state=ColorTransition(intArrayOf(0xFF000000.toInt()))
        val target=0xFFFFFFFF.toInt()
        state.retarget(intArrayOf(target),0)
        val before=state.color(0)
        assertThrows(IllegalArgumentException::class.java){state.hasTarget(target,0)}
        assertThrows(IllegalArgumentException::class.java){state.hasTarget(target,0,0)}
        assertThrows(IllegalArgumentException::class.java){state.hasTarget(intArrayOf(target,0))}
        assertEquals(before,state.color(0));assertTrue(state.running)
        assertTrue(state.hasTarget(target))
        assertThrows(IllegalArgumentException::class.java){ColorTransition(intArrayOf(1,2)).hasTarget(1)}
        assertThrows(IllegalArgumentException::class.java){ColorTransition(intArrayOf(1,2,3)).hasTarget(1,2)}
    }
}
