package smallthingz.ui.keyboard

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class GlideAdjacentKeysTest {
    private data class Key(val row:Int,val center:Double,val id:Int)
    private data class Pairing(val left:Key,val right:Key,val index:Int,val count:Int)
    @Test fun exactStableAdjacentPairAcrossMeasuredSplitAndReversedCenters(){
        val random=Random(793)
        repeat(64){trial->
            val keys=(0..2).flatMap{row->
                List(10-row){i->Key(row,12.0+i*27.5+(if(i>=5)trial else 0)+random.nextDouble(-1.0,1.0),i)}
                    .let{if(trial%7==0)it.reversed() else it}
            }.let{if(trial%11==0)it.shuffled(random) else it}
            for(row in 0..2){
                val expected=keys.filter{it.row==row}
                val samples=listOf(Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NaN,-0.0)+
                    expected.map{it.center}+List(80){random.nextDouble(-40.0,420.0)}
                for(x in samples){
                    val index=expected.indexOfFirst{x<it.center}.let{if(it<0)expected.lastIndex else it.coerceAtLeast(1)}
                    val oracle=Pairing(expected[index-1],expected[index],index,expected.size)
                    var actual:Pairing?=null
                    withAdjacentKeys(keys,{it.row==row},{it.center},x){a,b,n,count->
                        assertNull(actual);actual=Pairing(a,b,n,count)
                    }
                    assertEquals(oracle,actual)
                }
            }
        }
    }
    @Test fun emptyOrSingleRowCannotProduceAnAdjacentPair(){
        val key=Key(1,9.0,0)
        withAdjacentKeys(emptyList<Key>(),{true},{it.center},0.0){_,_,_,_->fail("empty row")}
        withAdjacentKeys(listOf(key),{true},{it.center},0.0){_,_,_,_->fail("single key")}
        withAdjacentKeys(listOf(key,key.copy(row=2)),{it.row==3},{it.center},0.0){_,_,_,_->fail("missing row")}
    }
}
