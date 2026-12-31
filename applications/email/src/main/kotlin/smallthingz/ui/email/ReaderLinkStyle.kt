package smallthingz.ui.email

/** For the reconstructed message only. Inline colors and button decoration take precedence. */
object ReaderLinkStyle {
    fun css(primary: Int): String {
        val color = (primary and 0xffffff).toString(16).padStart(6, '0')
        // Inline prose stays inline. For block and inline-block actions the width
        // limit must include padding and borders, including at enlarged text zoom.
        return "a{color:#$color}" +
            "a[href]{box-sizing:border-box;max-width:100%;min-width:0;overflow-wrap:anywhere;" +
            "text-underline-offset:0.16em;text-decoration-skip-ink:auto}" +
            "a[href]:focus-visible{outline:2px solid #$color;outline-offset:2px}"
    }

    // Rust emits display on reconstructed actions and always pairs an explicit
    // background with contrasting ink. Keep that pair, including nested labels.
    fun darkActions(link: Int, fallback: Int, ink: Int): String {
        fun hex(value: Int) = (value and 0xffffff).toString(16).padStart(6, '0')
        return """body a[href]:not([style*="display:"]){background-color:transparent!important;color:#${hex(link)}!important;text-decoration:underline!important}
          body a[href] span{color:inherit!important}
          body a[href][style*="display:"]:not([style*="background-color:"]){background-color:#${hex(fallback)}!important;color:#${hex(ink)}!important;text-decoration:none!important}"""
    }
}
