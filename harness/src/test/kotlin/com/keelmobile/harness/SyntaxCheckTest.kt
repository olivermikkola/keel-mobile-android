package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyntaxCheckTest {
    @Test
    fun validatesJsonCssAndUnsupportedExtensions() {
        assertTrue(SyntaxCheck.inspect("config.json", """{"ok":true,"n":42}""")!!.isValid)
        assertFalse(SyntaxCheck.inspect("config.json", """{"ok": }""")!!.isValid)

        assertTrue(SyntaxCheck.inspect("site.css", """body { content: "}"; /* } */ color: red; }""")!!.isValid)
        assertFalse(SyntaxCheck.inspect("site.css", """body { color: red;""")!!.isValid)
        assertFalse(SyntaxCheck.inspect("site.css", """body { /* unclosed""")!!.isValid)

        assertNull(SyntaxCheck.inspect("README.md", "# Just markdown"))
    }

    @Test
    fun validatesJavaScriptWithoutExecutingAndSkipsEsModules() {
        val valid = SyntaxCheck.inspect("app.js", "const add = (a, b) => a + b; add(1, 2);")
        assertNotNull(valid)
        assertTrue(valid.isValid)

        val broken = SyntaxCheck.inspect("app.js", "function broken( { return 1; }")
        assertNotNull(broken)
        assertFalse(broken.isValid)

        assertNull(SyntaxCheck.inspect("mod.js", "export const x = 1;"))
    }

    @Test
    fun validatesInlineHtmlStyleAndScriptBlocks() {
        assertNull(SyntaxCheck.inspect("plain.html", "<h1>Hello</h1><br><img src='a.png'>"))

        val validHtml = """
            <!doctype html>
            <html>
              <head>
                <style>body { color: #111; }</style>
                <script type="application/json">{"v":1}</script>
                <script src="external.js"></script>
              </head>
              <body><script>const x = 1 + 2;</script></body>
            </html>
        """.trimIndent()
        assertTrue(SyntaxCheck.inspect("index.html", validHtml)!!.isValid)

        val brokenCss = "<style>body { color: red;</style>"
        val cssRes = SyntaxCheck.inspect("index.html", brokenCss)!!
        assertFalse(cssRes.isValid)
        assertTrue(cssRes.message.contains("<style>"))

        val brokenJs = "<script>const x = (;</script>"
        val jsRes = SyntaxCheck.inspect("index.html", brokenJs)!!
        assertFalse(jsRes.isValid)
        assertTrue(jsRes.message.contains("<script>"))

        val missingClose = "<script>const x = 1;"
        assertFalse(SyntaxCheck.inspect("index.html", missingClose)!!.isValid)
    }
}
