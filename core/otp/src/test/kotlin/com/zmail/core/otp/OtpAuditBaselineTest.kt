package com.zmail.core.otp

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Automated port of all 91 fictional baseline cases from `build/otp-audit/Audit.java`
 * without modifying original expectations or hardcoding samples in production code.
 */
class OtpAuditBaselineTest {
    private val code = "083719"

    private fun check(group: String, name: String, subject: String, body: String, expected: String?) {
        val actual = OtpExtractor.extract(subject, body)
        val viaForList = OtpExtractor.forList(null, subject, body)
        assertEquals("forList diverged on [$group/$name]", actual, viaForList)
        assertEquals("[$group/$name] input=($subject | $body)", expected, actual)
    }

    private fun yes(name: String, sample: String, expected: String) =
        check("格式", name, sample, "", expected)

    private fun no(name: String, sample: String) =
        check("干扰", name, sample, "", null)

    @Test
    fun all52LanguageBaselineCasesPass() {
        val langs = listOf(
            Triple("简中", "您的验证码是 083719", "083719 是您的验证码"),
            Triple("繁中", "您的驗證碼為 083719", "083719 是您的驗證碼"),
            Triple("英语", "Your verification code is 083719", "083719 is your verification code"),
            Triple("韩语", "인증 코드는 083719입니다", "083719 코드를 사용하여 로그인하세요"),
            Triple("日语", "認証コードは 083719 です", "083719 はログインコードです"),
            Triple("西班牙语", "Tu código de verificación es 083719", "083719 es tu código de inicio de sesión"),
            Triple("葡萄牙语", "Seu código de verificação é 083719", "083719 é seu código de acesso"),
            Triple("法语", "Votre code de vérification est 083719", "083719 est votre code de connexion"),
            Triple("德语", "Ihr Bestätigungscode lautet 083719", "083719 ist Ihr Anmeldecode"),
            Triple("意大利语", "Il tuo codice di verifica è 083719", "083719 è il tuo codice di accesso"),
            Triple("俄语", "Ваш код подтверждения: 083719", "083719 — ваш код для входа"),
            Triple("乌克兰语", "Ваш код підтвердження: 083719", "083719 — ваш код для входу"),
            Triple("波兰语", "Twój kod weryfikacyjny: 083719", "083719 to Twój kod logowania"),
            Triple("荷兰语", "Uw verificatiecode is 083719", "083719 is uw inlogcode"),
            Triple("土耳其语", "Doğrulama kodunuz: 083719", "083719 giriş kodunuzdur"),
            Triple("阿拉伯语", "رمز التحقق الخاص بك هو 083719", "083719 هو رمز تسجيل الدخول"),
            Triple("波斯语", "کد تأیید شما: 083719", "083719 کد ورود شماست"),
            Triple("希伯来语", "קוד האימות שלך הוא 083719", "083719 הוא קוד הכניסה שלך"),
            Triple("印地语", "आपका सत्यापन कोड 083719 है", "083719 आपका लॉगिन कोड है"),
            Triple("泰语", "รหัสยืนยันของคุณคือ 083719", "083719 คือรหัสเข้าสู่ระบบของคุณ"),
            Triple("越南语", "Mã xác minh của bạn là 083719", "083719 là mã đăng nhập của bạn"),
            Triple("印尼语", "Kode verifikasi Anda adalah 083719", "083719 adalah kode masuk Anda"),
            Triple("马来语", "Kod pengesahan anda ialah 083719", "083719 ialah kod log masuk anda"),
            Triple("菲律宾语", "Ang iyong verification code ay 083719", "083719 ang iyong code sa pag-login"),
            Triple("瑞典语", "Din verifieringskod är 083719", "083719 är din inloggningskod"),
            Triple("捷克语", "Váš ověřovací kód je 083719", "083719 je váš přihlašovací kód")
        )
        assertEquals(26, langs.size)
        for ((lang, bodySample, subjectSample) in langs) {
            check("语言", "$lang·正文", "", bodySample, code)
            check("语言", "$lang·主题", subjectSample, "", code)
        }
    }

    @Test
    fun all25FormatBaselineCasesPass() {
        yes("韩语另一写法", "083719 코드를 입력하여 로그인하세요", code)
        yes("韩语数字在前", "083719 인증번호", code)
        yes("韩语分隔", "인증 코드: 083 719", code)
        yes("简中另一写法", "您的短信验证号码为 083719", code)
        yes("繁中登入", "您的登入碼為 083719", code)
        yes("英数混合", "Your verification code is AB12CD", "AB12CD")
        yes("纯字母", "Your security code is XQZKMP", "XQZKMP")
        yes("中文混合", "验证码：AB12CD", "AB12CD")
        yes("带前缀", "Your verification code is G-083719", "G-083719")
        yes("英文数字在前", "083719 is your sign-in code", code)
        yes("英文登录指令", "Use 083719 to log in", code)
        yes("英文一次性代码", "Your one-time code is 083719", code)
        yes("英文动态口令", "Your one-time passcode is 083719", code)
        yes("英文通用代码", "Your code is 083719", code)
        yes("空格", "OTP: 083 719", code)
        yes("连字符", "OTP: 083-719", code)
        yes("四四分段", "OTP: 0837-1920", "08371920")
        yes("零宽空格", "验证码：083\u200B719", code)
        yes("全角数字", "验证码：０８３７１９", code)
        yes("阿拉伯数字字形", "OTP: ٠٨٣٧١٩", code)
        yes("四位年份碰撞", "Your verification code is 2026", "2026")
        yes("八位", "OTP: 08371920", "08371920")
        check("格式", "多语言引用旧码", "Your verification code is 083719", "> 上次验证码：712345", code)
        check("格式", "预览距离", "Verification code", "x".repeat(160) + " " + code, code)
        check("格式", "长邮件尾部", "", "x".repeat(6010) + " OTP: " + code, code)
    }

    @Test
    fun all14NegativeBaselineCasesPass() {
        no("折扣码", "Use code 123456 to save 20% on your order")
        no("商品编码", "Your code is 123456 for the summer sale")
        no("快递单号", "Tracking number: 12345678")
        no("韩文订单", "주문번호 12345678 상품 코드")
        no("日期", "Verification code expires on 2026-12-29")
        no("链接参数", "Verification code unavailable. https://example.invalid/?id=834562")
        no("电话", "OTP unavailable. Call +1 800 555 0199")
        no("工单号", "Verification code not received? Ticket #123456")
        no("安全提示", "Never share your OTP. Account ending in 4381")
        no("订单号", "验证码发送失败，订单号：123456")
        no("金额", "验证码发送失败，金额 1200 元")
        no("数字截断", "OTP: 12345678901")
        no("无关韩文", "Meta 계정에 조치가 필요합니다. 30일 이내에 조치를 취하세요.")
        no("单词含otp", "Hotpot restaurant 834562")
    }
}
