package com.zmail.core.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Extended multilingual, fictional provider-format, HTML hidden-node, quote/expiry,
 * Unicode digit, and performance/safety tests for OtpExtractor (zero AI, fictional data only).
 */
class OtpMultilingualAndEdgeTest {

    @Test
    fun supportsAtLeast30DistinctLanguagesWithPositivesAndNegatives() {
        assertTrue(
            "Expected >= 30 distinct languages (zh counted once), got ${OtpExtractor.SUPPORTED_LANGUAGE_COUNT}",
            OtpExtractor.SUPPORTED_LANGUAGE_COUNT >= 30
        )

        val extraLanguages = listOf(
            Triple("da", "Din bekræftelseskode er 049218", "Ordrenummer 123456 rabat"),
            Triple("no", "Din bekreftelseskode er 049218", "Ordrenummer 123456 rabatt"),
            Triple("fi", "Vahvistuskoodisi on 049218", "Tilausnumero 123456 alennus"),
            Triple("el", "Ο κωδικός επαλήθευσης είναι 049218", "Αριθμός παραγγελίας 123456"),
            Triple("ro", "Codul de verificare este 049218", "Număr comandă 123456 reducere"),
            Triple("hu", "Az ellenőrző kód: 049218", "Rendelésszám 123456 kedvezmény"),
            Triple("bn", "আপনার যাচাইকরণ কোড হল 049218", "অর্ডার নম্বর 123456")
        )
        for ((lang, positive, negative) in extraLanguages) {
            assertEquals("Positive failed for $lang: $positive", "049218", OtpExtractor.extract(null, positive))
            assertNull("Negative false-positive for $lang: $negative", OtpExtractor.extract(null, negative))
        }

        // Additional per-language negatives across core scripts
        val negatives = listOf(
            "订单编号：88990011，实付金额 299 元",
            "Order #445566 confirmed. Total: $129.00",
            "주문번호: 556677, 결제금액 12000원",
            "注文番号: 667788 合計 5000円",
            "Número de pedido: 778899, descuento 15%",
            "Numéro de commande: 889900, montant 49 EUR",
            "Bestellnummer: 990011, Preis 89 EUR",
            "Номер заказа: 112233, сумма 1500 RUB",
            "رقم الطلب: 223344",
            "שלום, מספר הזמנה: 334455",
            "ऑर्डर नंबर: 445566",
            "หมายเลขคำสั่งซื้อ: 556677",
            "Mã đơn hàng: 667788, giảm giá 20%",
            "Nomor pesanan: 778899, diskon 10%"
        )
        for (sample in negatives) {
            assertNull("Unexpected OTP for negative sample: $sample", OtpExtractor.extract(null, sample))
        }
    }

    @Test
    fun fictionalProviderStyleFormats() {
        // Fictional Meta-like formats (not real provider captures)
        assertEquals("062714", OtpExtractor.extract("062714 코드를 사용하여 로그인하세요", "안녕하세요. 로그인을 계속하려면 위 코드를 입력하세요."))
        assertEquals("58291043", OtpExtractor.extract("58291043 is your confirmation code", "Enter this confirmation code to confirm your account."))
        assertNull(OtpExtractor.extract("Meta 계정에 조치가 필요합니다", "30일 이내에 조치를 취하세요."))

        // Fictional Google-like formats
        assertEquals("G-041928", OtpExtractor.extract("Verification code", "Your Google verification code is G-041928."))
        assertEquals("G-918273", OtpExtractor.extract(null, "G-918273 is your Google verification code."))
        assertNull(OtpExtractor.extract("Google Security Alert", "New sign-in from device #482910 on 2026-12-29."))

        // Fictional Microsoft-like formats
        assertEquals("0384712", OtpExtractor.extract("Your single-use code", "Your security code is 0384712. If you didn't request this, ignore."))
        assertEquals("094827", OtpExtractor.extract("Microsoft account security code", "Security code: 094827"))
        assertNull(OtpExtractor.extract("Microsoft receipt", "Order 849201 billed $19.99 USD."))

        // Fictional OpenAI-like formats
        assertEquals("047291", OtpExtractor.extract("Your login code", "Your temporary login code is: 047291\nExpires in 10 minutes."))
        assertEquals("728194", OtpExtractor.extract("OpenAI - 728194 is your verification code", "Use this code to sign in."))
        assertNull(OtpExtractor.extract("OpenAI API usage", "Your invoice for $20.00 is ready. Reference 482910."))

        // Fictional Apple-like formats
        assertEquals("019283", OtpExtractor.extract("Verify your Apple Account", "Your verification code is:\n019283\nDon't share this code with anyone."))
        assertEquals("482910", OtpExtractor.extract("Your Apple Account Code is 482910", "Enter this code on your device."))
        assertNull(OtpExtractor.extract("Your receipt from Apple", "Document No. 12345678, Total $9.99"))
    }

    @Test
    fun unicodeDecimalDigitsZeroWidthAndGrouping() {
        // Persian / Extended Arabic-Indic digits
        assertEquals("083719", OtpExtractor.extract(null, "کد تأیید شما: ۰۸۳۷۱۹"))
        // Devanagari digits
        assertEquals("083719", OtpExtractor.extract(null, "आपका सत्यापन कोड ०८३७१९ है"))
        // Bengali digits
        assertEquals("083719", OtpExtractor.extract(null, "আপনার যাচাইকরণ কোড হল ০৮৩৭১৯"))
        // Thai digits
        assertEquals("083719", OtpExtractor.extract(null, "รหัสยืนยันของคุณคือ ๐๘๓๗๑๙"))
        // Fullwidth letters + digits + colon
        assertEquals("083719", OtpExtractor.extract(null, "ＯＴＰ：０８３７１９"))
        // Multiple zero-width / soft-hyphen / bidi chars inside digits
        assertEquals("083719", OtpExtractor.extract(null, "验证码：08\u200B3\u200C7\u200D1\uFEFF9"))
        assertEquals("083719", OtpExtractor.extract(null, "OTP: 08\u00AD37\u206019"))
        // 2+2+2 and single-digit spacing
        assertEquals("083719", OtpExtractor.extract(null, "Verification code: 08 37 19"))
        assertEquals("083719", OtpExtractor.extract(null, "Verification code: 0 8 3 7 1 9"))
        // Stopwords must never match as pure-letter OTP
        assertNull(OtpExtractor.extract(null, "Your security code is PLEASE"))
        assertNull(OtpExtractor.extract(null, "Your security code is VERIFY"))
        assertNull(OtpExtractor.extract(null, "Your security code is GOOGLE"))
    }

    @Test
    fun prioritizesFreshSubjectAndBodyOverQuotedForwardedAndExpiredCodes() {
        assertEquals(
            "091234",
            OtpExtractor.extract(
                "Security alert",
                "Your new verification code is 091234.\n\n> On 2026-12-01, sender wrote:\n> Your verification code is 777888."
            )
        )
        assertEquals(
            "065432",
            OtpExtractor.extract(
                "Your verification code is 065432",
                "-----Original Message-----\nVerification code: 112233"
            )
        )
        assertEquals(
            "054321",
            OtpExtractor.extract(
                null,
                "Previous expired code: 111222.\nYour verification code is 054321."
            )
        )
        assertEquals(
            "083719",
            OtpExtractor.extract(
                "Verification code",
                "Your verification code is 083719 > 上次验证码：712345"
            )
        )
    }

    @Test
    fun htmlHiddenNodesAndSplitDigitsAvoidFalseConcatenation() {
        val hiddenPreheaderHtml = """
            <html>
              <head>
                <style>
                  .my-secret-preheader { display: none; }
                  #offscreen-note { text-indent: -9999px; }
                  @media (max-width: 600px) { .mobile-visible { display: none; } }
                </style>
              </head>
              <body>
                <div style="display:none">Your verification code is 999888</div>
                <span style="visibility:hidden">OTP: 888777</span>
                <p style="opacity:0">Security code: 777666</p>
                <p style="font-size:0px">Login code: 666555</p>
                <div style="max-height:0;overflow:hidden">Verification code: 555444</div>
                <div class="my-secret-preheader">Passcode: 444333</div>
                <div id="offscreen-note">OTP: 333222</div>
                <div hidden>Verification code: 222111</div>
                <div aria-hidden="true">Auth code: 111000</div>
                <!-- Verification code: 000999 -->
                <script>var x = "OTP: 121212";</script>
                <p class="mobile-visible">Your verification code is 048291.</p>
              </body>
            </html>
        """.trimIndent()
        assertEquals("048291", OtpExtractor.extractFromHtml("Sign in", hiddenPreheaderHtml))

        val splitDigitBoxesHtml = """
            <html><body>
              <p>Enter your verification code:</p>
              <table><tr>
                <td>0</td><td>8</td><td>3</td><td>7</td><td>1</td><td>9</td>
              </tr></table>
            </body></html>
        """.trimIndent()
        assertEquals("083719", OtpExtractor.extractFromHtml("Login", splitDigitBoxesHtml))

        val adjacentNonOtpSpansHtml = """
            <html><body>
              <p>Order summary: <span>12</span><span>34</span><span>56</span> items shipped.</p>
            </body></html>
        """.trimIndent()
        assertNull(OtpExtractor.extractFromHtml("Order update", adjacentNonOtpSpansHtml))
    }

    @Test
    fun hiddenOnlyHtmlNeverReintroducesDecoyViaFallbackOrForList() {
        val hiddenOnly = "<div style='display:none'>Your verification code: 498735</div>"
        val decoyDerivedPlain = "Your verification code: 498735"

        // Exact Astra reproducer: extractFromHtml and extractDetailed must ignore fallback decoy.
        assertNull(OtpExtractor.extractFromHtml("Login", hiddenOnly, decoyDerivedPlain))
        assertNull(OtpExtractor.extractDetailed("Login", decoyDerivedPlain, hiddenOnly))
        assertNull(OtpExtractor.forList(null, "Login", hiddenOnly))

        // Other hidden variants with decoy fallback must also return null.
        val variants = listOf(
            "<span style='visibility:hidden'>OTP: 498735</span>",
            "<p style='opacity:0'>Security code: 498735</p>",
            "<div hidden>Verification code: 498735</div>",
            "<div aria-hidden='true'>Auth code: 498735</div>",
            "<style>.ph{display:none}</style><div class='ph'>Your verification code: 498735</div>",
            "<!-- Your verification code: 498735 -->",
            "<script>var code='Your verification code: 498735';</script>",
            "<details>Your verification code: 498735</details>"
        )
        for (html in variants) {
            assertNull("Decoy leaked for: $html", OtpExtractor.extractFromHtml("Login", html, decoyDerivedPlain))
            assertNull("extractDetailed leaked for: $html", OtpExtractor.extractDetailed("Login", decoyDerivedPlain, html))
            assertNull("forList leaked for: $html", OtpExtractor.forList(null, "Login", html))
        }

        // Legitimate subject code must still be extracted even when HTML is hidden-only.
        assertEquals(
            "062714",
            OtpExtractor.extractFromHtml("062714 코드를 사용하여 로그인하세요", hiddenOnly, decoyDerivedPlain)
        )
        assertEquals(
            "062714",
            OtpExtractor.forList(null, "062714 코드를 사용하여 로그인하세요", hiddenOnly)
        )

        // Legitimate plain-text email (with angle-bracket address) is unaffected.
        assertEquals(
            "073915",
            OtpExtractor.extract("Login", "From <auth@example.invalid>: Your verification code is 073915.")
        )
        assertEquals(
            "073915",
            OtpExtractor.forList(null, "Login", "Your verification code is 073915.")
        )

        // Multipart email with image-only HTML (no hidden nodes) keeps real plain text fallback.
        assertEquals(
            "082419",
            OtpExtractor.extractFromHtml(
                "Login",
                "<html><body><img src='cid:logo'></body></html>",
                "Your verification code is 082419."
            )
        )
    }

    @Test
    fun longEmailAndPerformanceSafety() {
        val hugeBody = "lorem ipsum dolor sit amet ".repeat(8_000) + "\nYour verification code is 073915."
        val startMs = System.currentTimeMillis()
        val result = OtpExtractor.extract("Login", hugeBody)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals("073915", result)
        assertTrue("Expected fast bounded extraction (< 1000ms), took ${elapsedMs}ms", elapsedMs < 1000L)

        // Repeated adversarial characters with no digits
        val adversarial = "verification code ".repeat(3_000) + "a".repeat(20_000)
        val advStart = System.currentTimeMillis()
        assertNull(OtpExtractor.extract(null, adversarial))
        val advElapsed = System.currentTimeMillis() - advStart
        assertTrue("Adversarial input took too long: ${advElapsed}ms", advElapsed < 1000L)
    }

    @Test
    fun brandMentionAloneNeverExtractsNumbers() {
        assertNull(OtpExtractor.extract("Google", "Your storage usage is 15360 MB"))
        assertNull(OtpExtractor.extract("Meta", "30 days left before account review"))
        assertNull(OtpExtractor.extract("Apple", "Ticket 849201 update"))
        assertNull(OtpExtractor.extract("Microsoft", "Invoice 20261229"))
        assertNull(OtpExtractor.extract("OpenAI", "Case #554433 resolved"))
    }
}
