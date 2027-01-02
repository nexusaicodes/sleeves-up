package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals

/** Links against the reply they came in: RFC 3986 §5.4's own examples, templates and what is no URI. */
class UriReferenceTest {
    private fun assertResolves(expected: String, href: String, base: String = "http://a/b/c/d;p?q") =
        assertEquals(expected, UriReference.resolve(base, href), href)

    @Test
    fun `the normal examples of RFC 3986`() {
        assertResolves("g:h", "g:h")
        assertResolves("http://a/b/c/g", "g")
        assertResolves("http://a/b/c/g", "./g")
        assertResolves("http://a/b/c/g/", "g/")
        assertResolves("http://a/g", "/g")
        assertResolves("http://g", "//g")
        assertResolves("http://a/b/c/d;p?y", "?y")
        assertResolves("http://a/b/c/g?y", "g?y")
        assertResolves("http://a/b/c/d;p?q#s", "#s")
        assertResolves("http://a/b/c/g?y#s", "g?y#s")
        assertResolves("http://a/b/c/;x", ";x")
        assertResolves("http://a/b/c/d;p?q", "")
        assertResolves("http://a/b/c/", ".")
        assertResolves("http://a/b/c/", "./")
        assertResolves("http://a/b/", "..")
        assertResolves("http://a/b/g", "../g")
        assertResolves("http://a/", "../..")
        assertResolves("http://a/g", "../../g")
    }

    @Test
    fun `the abnormal examples of RFC 3986`() {
        assertResolves("http://a/g", "../../../g")
        assertResolves("http://a/g", "/./g")
        assertResolves("http://a/g", "/../g")
        assertResolves("http://a/b/c/g.", "g.")
        assertResolves("http://a/b/c/..g", "..g")
        assertResolves("http://a/b/c/g/h", "./g/./h")
        assertResolves("http://a/b/c/h", "g/../h")
        assertResolves("http://a/b/c/g;x=1/y", "g;x=1/./y")
        assertResolves("http://a/b/c/g?y/../x", "g?y/../x")
    }

    @Test
    fun `a base with no path takes a relative link under its root`() {
        assertResolves("https://h/log", "log", base = "https://h")
        assertResolves("https://h:8443/log?a=1", "log?a=1", base = "https://h:8443")
    }

    @Test
    fun `only the part before a template's expressions is resolved`() {
        assertResolves("https://h/log{?after,limit}", "log{?after,limit}", base = "https://h/account")
        assertResolves(
            "https://h/log?after=2{&anchor_seq}",
            "/log?after=2{&anchor_seq}",
            base = "https://h/log?after=1",
        )
        assertResolves("https://h/parts/{id}/{no}", "parts/{id}/{no}", base = "https://h/account")
        assertResolves("https://h/account{?x}", "{?x}", base = "https://h/account")
    }

    @Test
    fun `a malformed link is kept as it was written`() {
        for (href in listOf("/a b", "/log?after=%zz", "/cent%2", "1x:/y", "/caf\u00e9", "/a|b{?after}")) {
            assertResolves(href, href, base = "https://h/account")
        }
        assertResolves("/log", "/log", base = "not a uri")
        assertResolves("/log", "/log", base = "/relative")
    }
}
