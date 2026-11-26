package com.firepay.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class CoreTest {
    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun payload(key: String, amt: Long = 18000) = VoucherPayload(
        id = "v1", ts = 1_700_000_000_000, seq = 1, dev = "d1",
        payer = Payer("buyer", "Asha", "asha@okbank", key),
        payee = Payee("Ramesh Kirana", upi = "ramesh@okaxis"),
        amt = amt, items = listOf(VoucherItem("Milk", 2.0)), note = "2 Milk, 1 Bread",
    )

    // ---------- interop with the web app ----------

    @Test fun `verifies a voucher signed by the web app`() {
        val code = javaClass.getResource("/web-voucher.txt")!!.readText()
        val d = Vouchers.decode(code)
        assertTrue("web voucher should verify: $d", d is Decoded.Ok)
        val p = (d as Decoded.Ok).voucher.payload
        assertEquals(18050L, p.amt)
        assertEquals("2 दूध, ₹180.50", p.note)
        assertEquals(0.5, p.items[1].q, 0.0)
        assertEquals(2500L, p.items[1].p)
    }

    @Test fun `rejects the web voucher once its amount is edited`() {
        val code = javaClass.getResource("/web-voucher.txt")!!.readText()
        val (prefix, body, sig) = code.split(".")
        val edited = String(Crypto.unb64url(body)).replace("\"amt\":18050", "\"amt\":98050")
        assertTrue(Vouchers.decode("$prefix.${Crypto.b64url(edited.toByteArray())}.$sig") is Decoded.Bad)
    }

    @Test fun `writes JSON the web app can read`() {
        val kp = keyPair()
        val signed = Vouchers.sign(payload(Crypto.exportPublicKey(kp.public)).copy(note = "2 दूध, ₹180.50"), kp.private)
        // web-vector.mjs --verify checks this file with WebCrypto, the same way the web app does.
        java.io.File("build/interop").mkdirs()
        java.io.File("build/interop/android-voucher.txt").writeText(signed.code)
        // Optional fields are omitted (not null) and whole quantities have no ".0", matching JSON.stringify.
        assertFalse(signed.body.contains("null"))
        assertTrue(signed.body.contains("\"q\":2}"))
        assertTrue(signed.body.startsWith("{\"v\":1,\"id\":\"v1\""))
    }

    // ---------- vouchers and signatures ----------

    @Test fun `round-trips and verifies offline`() {
        val kp = keyPair()
        val signed = Vouchers.sign(payload(Crypto.exportPublicKey(kp.public)), kp.private)
        val d = Vouchers.decode(signed.code)
        assertTrue(d is Decoded.Ok)
        assertEquals(18000L, (d as Decoded.Ok).voucher.payload.amt)
        assertEquals(signed.hash, d.voucher.hash)
    }

    @Test fun `rejects a voucher signed by a different key`() {
        val a = keyPair()
        val b = keyPair()
        val forged = Vouchers.sign(payload(Crypto.exportPublicKey(a.public)), b.private)
        assertTrue(Vouchers.decode(forged.code) is Decoded.Bad)
    }

    @Test fun `rejects garbage`() {
        assertTrue(Vouchers.decode("hello") is Decoded.Bad)
        assertTrue(Vouchers.decode("FPV1.!!!.???") is Decoded.Bad)
    }

    @Test fun `DER and P1363 conversions are inverse`() {
        repeat(50) {
            val kp = keyPair()
            val sig = Crypto.sign(kp.private, "message $it".toByteArray())
            val raw = Crypto.unb64url(sig)
            assertEquals(64, raw.size)
            assertTrue(raw.contentEquals(Crypto.derToP1363(Crypto.p1363ToDer(raw))))
            assertTrue(Crypto.verify(Crypto.exportPublicKey(kp.public), "message $it".toByteArray(), sig))
        }
    }

    @Test fun `public keys export as 65-byte raw points and import back`() {
        val kp = keyPair()
        val raw = Crypto.exportPublicKey(kp.public)
        assertEquals(65, Crypto.unb64url(raw).size)
        assertTrue(Crypto.importPublicKey(raw).encoded.contentEquals(kp.public.encoded))
    }

    // ---------- rule parser ----------

    @Test fun `reads amount, payee and items`() {
        val b = RuleParse.parse("₹180 Ramesh Kirana, 2 doodh 1 bread")
        assertEquals(180.0, b.amount, 0.0)
        assertEquals("Ramesh Kirana", b.payee)
        assertEquals(listOf(BillItem("Milk", 2.0), BillItem("Bread", 1.0)), b.items)
        assertEquals("2 Milk, 1 Bread", b.note)
    }

    @Test fun `understands Hindi number words`() {
        assertEquals(150.0, RuleParse.parse("dedh sau auto wale ko").amount, 0.0)
        assertEquals(250.0, RuleParse.parse("Gupta medical ko dhai sau").amount, 0.0)
    }

    @Test fun `finds split partners`() {
        assertEquals(listOf("Rahul", "Priya"), RuleParse.parse("Split ₹600 dinner equally with Rahul and Priya").splitWith)
    }

    // ---------- risk rules ----------

    private val base = RiskInput(18000, "", emptyList(), emptyList(), 200000, 500000, 3.0)

    @Test fun `flags lookalike payee names`() {
        val s = RiskRules.numericSignals(base.copy(payee = "Ramesh Kiranaa", merchants = listOf("Ramesh Kirana")))
        assertEquals("Ramesh Kirana", s.first { it.kind == "lookalike" }.suggestion)
    }

    @Test fun `does not flag the exact merchant`() {
        assertEquals(emptyList<RiskSignal>(), RiskRules.numericSignals(base.copy(payee = "ramesh kirana", merchants = listOf("Ramesh Kirana"))))
    }

    @Test fun `enforces the offline voucher cap`() {
        val s = RiskRules.numericSignals(base.copy(amountPaise = 300000, payee = "X"))
        assertTrue(s.any { it.kind == "cap" && it.level == RiskLevel.H })
    }

    @Test fun `flags an amount far above the usual`() {
        val now = 1_700_000_000_000
        val history = listOf(4000L, 5000L, 6000L).map { SentPayment(it, now - 86_400_000L * 2) }
        val s = RiskRules.numericSignals(base.copy(amountPaise = 40000, history = history, now = now))
        assertEquals(RiskLevel.H, s.first { it.kind == "amount" }.level)
    }

    // ---------- UPI and money ----------

    @Test fun `builds and parses standard UPI links`() {
        val link = Upi.link("ramesh@okaxis", "Ramesh Kirana", 36000, "FirePay")
        assertTrue(link.contains("am=360.00"))
        assertTrue(link.contains("pn=Ramesh%20Kirana"))
        assertEquals(UpiPayee("ramesh@okaxis", "Ramesh Kirana"), Upi.parseQr(link))
        assertEquals(null, Upi.parseQr("https://example.com"))
    }

    @Test fun `formats rupees the Indian way`() {
        assertEquals("₹1,80,000", rupees(18_000_000))
        assertEquals("₹180.50", rupees(18050))
    }
}
