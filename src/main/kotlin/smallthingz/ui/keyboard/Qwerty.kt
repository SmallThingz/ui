package smallthingz.ui.keyboard
object Qwerty {
    const val digits="1234567890"
    val letters=listOf("qwertyuiop","asdfghjkl","zxcvbnm")
    val symbols=listOf("₿₹£¥^_=<>~","@#€%&-+()","*!?'\";/")
    val extended=listOf("~`|•√π÷×{}","£¥^°=<>[]","_#%$\\©®")
    val top=listOf("!¹","@²","#³","$₿","%‰","^√","&π","*×","({",")}")
    val variants=listOf("!¡","@~","#éèêë","$₹€£¥₿","%‰","^√°","&úùüû","*íìïî","(óòöôø",")π°",
        "@áàâäåæ","#ß§","$₿₹","%‰","&|","-_–—","+=", "([{<",")]}>", "*×÷","\"“”","'ç©®",":;",";…","!¡ñ","?¿")
    fun alternate(index:Int,numbers:Boolean)=if(index<10 && !numbers) digits[index]+variants[index] else variants[index]
    const val comma=";:`~"
    const val period="?!…/\\•"
}
