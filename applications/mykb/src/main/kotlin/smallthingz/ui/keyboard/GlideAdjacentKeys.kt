package smallthingz.ui.keyboard

// Select the same adjacent centers as filter(row).indexOfFirst(center > x),
// clamped to the first/last pair, without a temporary row list per raw touch
// sample. Preserve encounter order and read live key geometry.
internal inline fun <T:Any> withAdjacentKeys(points:List<T>,belongs:(T)->Boolean,
    center:(T)->Double,x:Double,consume:(T,T,Int,Int)->Unit){
    var count=0
    var previous:T?=null
    var left:T?=null
    var right:T?=null
    var index=-1
    var beforeFirst=false
    for(i in points.indices){
        val key=points[i]
        if(!belongs(key))continue
        if(count==0)beforeFirst=x<center(key)
        else if(index<0){
            // Keep the most recent pair as the fallback if no center exceeds x.
            left=previous;right=key
            if(beforeFirst || x<center(key))index=count
        }
        previous=key
        count++
    }
    if(count<2)return
    consume(checkNotNull(left),checkNotNull(right),if(index<0)count-1 else index,count)
}
