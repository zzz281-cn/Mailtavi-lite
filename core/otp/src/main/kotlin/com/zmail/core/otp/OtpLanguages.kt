package com.zmail.core.otp

/**
 * Declarative multilingual OTP lexicon covering 32 distinct languages
 * (Simplified and Traditional Chinese count as one language).
 *
 * All phrases are stored in lowercase and normalized without zero-width characters.
 * No AI, no network calls, no hardcoded test samples.
 */
internal object OtpLanguages {
    data class LanguageSpec(
        val code: String,
        val displayName: String,
        /** Strong, unambiguous authentication / one-time code labels. */
        val strongLabels: List<String>,
        /** Shorter or slightly more generic code labels that still carry auth meaning when paired with auth verbs. */
        val genericLabels: List<String> = emptyList(),
        /** Verbs/phrases indicating login/verify intent when near a candidate code. */
        val actionPhrases: List<String> = emptyList(),
        /** Copulas/particles often appearing between label and code (or code and label). */
        val copulas: List<String> = emptyList(),
        /** Words indicating an expired/previous/superseded code. */
        val oldCodeMarkers: List<String> = emptyList(),
        /** Words indicating promo/order/logistics/billing/phone/account-suffix context. */
        val negativeLabels: List<String> = emptyList(),
        /** Words indicating the OTP could not be sent or is unavailable. */
        val unavailableMarkers: List<String> = emptyList()
    )

    /**
     * 32 distinct languages (zh counts Simplified + Traditional as one).
     */
    val ALL: List<LanguageSpec> = listOf(
        LanguageSpec(
            code = "zh",
            displayName = "中文（简/繁）",
            strongLabels = listOf(
                "验证码", "校验码", "动态码", "安全码", "登录码", "登入码", "确认码",
                "一次性密码", "一次性验证码", "临时密码", "临时验证码", "激活码",
                "短信验证号码", "验证号码", "短信验证码", "动态口令", "认证码",
                "双重验证码", "二步验证码", "两步验证码", "登录验证码", "登入验证码",
                "注册验证码", "身份验证码", "安全验证码", "手机验证码", "邮箱验证码"
            ),
            genericLabels = listOf("口令", "验证数字"),
            actionPhrases = listOf("用于登录", "完成登录", "完成验证", "验证您的", "安全验证", "身份验证", "登入账号", "登录账号"),
            copulas = listOf("为", "是", "如下"),
            oldCodeMarkers = listOf("上次", "上一次", "之前", "先前", "旧的", "旧验证码", "已过期", "已失效", "过期验证码"),
            negativeLabels = listOf(
                "订单号", "订单编号", "订单", "单号", "运单号", "运单", "快递单号", "物流单号",
                "金额", "总价", "实付", "价格", "费用", "余额", "退款",
                "电话", "手机号", "联系电话", "客服电话", "热线", "传真",
                "邮编", "邮政编码", "端口", "工单号", "工单", "发票号", "发票",
                "尾号", "卡号", "账号尾号", "优惠码", "折扣码", "兑换码", "推荐码", "邀请码", "商品码", "券码"
            ),
            unavailableMarkers = listOf("发送失败", "获取失败", "无法发送", "未收到", "不可用", "暂不可用")
        ),
        LanguageSpec(
            code = "en",
            displayName = "English",
            strongLabels = listOf(
                "verification code", "security code", "sign-in code", "signin code",
                "sign in code", "login code", "log-in code", "log in code",
                "one-time password", "one time password", "one-time passcode", "one time passcode",
                "one-time code", "one time code", "one-time pin", "one time pin",
                "confirmation code", "confirm code", "authentication code", "auth code",
                "2fa code", "two-factor code", "two factor code", "two-step code",
                "mfa code", "passcode", "otp", "pin code", "recovery code",
                "access code", "verify code", "email verification code", "login pin"
            ),
            genericLabels = listOf("your code", "use code", "enter code", "the code", "account code"),
            actionPhrases = listOf(
                "to log in", "to login", "to sign in", "to signin", "to verify",
                "to confirm", "to authenticate", "to complete your login",
                "to complete sign-in", "to access your account", "for logging in", "for signing in"
            ),
            copulas = listOf("is", "was", "are"),
            oldCodeMarkers = listOf("previous", "old code", "prior code", "expired", "no longer valid", "already used", "last code"),
            negativeLabels = listOf(
                "order number", "order no", "order id", "order #", "order",
                "invoice number", "invoice no", "invoice", "receipt",
                "ticket number", "ticket #", "ticket", "case number", "case #", "case id",
                "tracking number", "tracking no", "tracking id", "tracking", "shipment", "parcel", "waybill",
                "phone number", "phone", "telephone", "tel", "mobile", "fax", "call", "hotline",
                "zip code", "zip", "postal code", "postal", "postcode", "port", "ext",
                "price", "total", "amount", "subtotal", "balance", "fee", "cost",
                "usd", "eur", "gbp", "rmb", "cny", "jpy", "krw", "hkd", "twd", "inr",
                "account ending in", "card ending in", "ending in", "last 4", "last four",
                "promo code", "discount code", "coupon code", "coupon", "voucher", "gift code",
                "product code", "item code", "sku", "referral code", "invite code",
                "discount", "save", "off", "summer sale", "winter sale", "flash sale", "sale", "offer"
            ),
            unavailableMarkers = listOf("unavailable", "not received", "failed to send", "could not send", "never share")
        ),
        LanguageSpec(
            code = "ko",
            displayName = "한국어",
            strongLabels = listOf(
                "인증 코드", "인증코드", "인증 번호", "인증번호",
                "로그인 코드", "로그인코드", "로그인 번호", "로그인번호",
                "보안 코드", "보안코드", "확인 코드", "확인코드",
                "일회용 비밀번호", "일회용 암호", "일회용 코드", "임시 비밀번호",
                "본인 확인 번호", "본인확인번호", "2단계 인증 코드",
                "코드를 사용하여 로그인", "코드를 사용해 로그인", "코드로 로그인",
                "코드를 입력하여 로그인", "코드를 입력해 로그인", "코드로 본인 확인"
            ),
            genericLabels = listOf("코드"),
            actionPhrases = listOf(
                "코드를 사용하여 로그인", "코드를 사용해 로그인", "코드로 로그인",
                "코드를 입력하여 로그인", "코드를 입력해 로그인", "로그인하세요", "인증하세요", "본인 확인"
            ),
            copulas = listOf("는", "은", "입니다", "이에요", "예요", "이"),
            oldCodeMarkers = listOf("이전", "지난", "기존", "만료된", "만료", "오래된"),
            negativeLabels = listOf(
                "주문번호", "주문 번호", "송장번호", "송장", "운송장", "배송", "전화번호", "전화",
                "우편번호", "결제금액", "금액", "가격", "상품 코드", "상품코드", "할인 코드", "할인코드",
                "쿠폰", "할인", "프로모션", "계좌번호", "카드번호", "끝자리", "문의번호"
            ),
            unavailableMarkers = listOf("발송 실패", "전송 실패", "받지 못하셨", "사용 불가")
        ),
        LanguageSpec(
            code = "ja",
            displayName = "日本語",
            strongLabels = listOf(
                "認証コード", "確認コード", "ログインコード", "セキュリティコード",
                "ワンタイムパスワード", "ワンタイムコード", "パスコード", "認証番号",
                "確認番号", "二段階認証コード", "2段階認証コード", "一時パスワード"
            ),
            actionPhrases = listOf("ログインしてください", "ログインコードです", "認証コードです", "本人確認", "サインイン"),
            copulas = listOf("は", "です", "となります"),
            oldCodeMarkers = listOf("前回", "以前", "古い", "期限切れ", "無効"),
            negativeLabels = listOf(
                "注文番号", "追跡番号", "お問い合わせ番号", "伝票番号", "電話番号", "郵便番号",
                "金額", "合計", "価格", "請求", "商品コード", "クーポン", "割引", "プロモーション", "末尾"
            ),
            unavailableMarkers = listOf("送信に失敗", "届かない", "利用できません")
        ),
        LanguageSpec(
            code = "es",
            displayName = "Español",
            strongLabels = listOf(
                "código de verificación", "codigo de verificacion",
                "código de inicio de sesión", "codigo de inicio de sesion",
                "código de seguridad", "codigo de seguridad",
                "código de confirmación", "codigo de confirmacion",
                "código de acceso", "codigo de acceso",
                "contraseña de un solo uso", "clave de un solo uso",
                "código temporal", "código único", "codigo unico"
            ),
            actionPhrases = listOf("para iniciar sesión", "para verificar", "inicia sesión"),
            copulas = listOf("es", "son"),
            oldCodeMarkers = listOf("anterior", "expirado", "vencido", "antiguo"),
            negativeLabels = listOf(
                "número de pedido", "numero de pedido", "pedido", "factura", "teléfono", "telefono",
                "código postal", "codigo postal", "envío", "seguimiento", "importe", "total", "precio",
                "descuento", "cupón", "cupon", "oferta", "promoción", "terminada en"
            )
        ),
        LanguageSpec(
            code = "pt",
            displayName = "Português",
            strongLabels = listOf(
                "código de verificação", "codigo de verificacao",
                "código de acesso", "codigo de acesso",
                "código de segurança", "codigo de seguranca",
                "código de confirmação", "codigo de confirmacao",
                "código de login", "codigo de login",
                "senha de uso único", "senha descartável", "código único"
            ),
            actionPhrases = listOf("para entrar", "para fazer login", "para verificar"),
            copulas = listOf("é", "e"),
            oldCodeMarkers = listOf("anterior", "expirado", "antigo"),
            negativeLabels = listOf(
                "número do pedido", "pedido", "fatura", "nota fiscal", "telefone", "cep",
                "rastreamento", "valor", "total", "preço", "desconto", "cupom", "oferta", "promoção", "final"
            )
        ),
        LanguageSpec(
            code = "fr",
            displayName = "Français",
            strongLabels = listOf(
                "code de vérification", "code de verification",
                "code de connexion", "code de sécurité", "code de securite",
                "code de confirmation", "code d'accès", "code d’accès", "code d'acces",
                "mot de passe à usage unique", "code à usage unique", "code temporaire"
            ),
            actionPhrases = listOf("pour vous connecter", "pour vérifier", "connexion"),
            copulas = listOf("est", "sont"),
            oldCodeMarkers = listOf("précédent", "precedent", "expiré", "expire", "ancien"),
            negativeLabels = listOf(
                "numéro de commande", "commande", "facture", "téléphone", "telephone",
                "code postal", "suivi", "livraison", "montant", "total", "prix",
                "réduction", "promo", "coupon", "offre", "soldes", "se terminant par"
            )
        ),
        LanguageSpec(
            code = "de",
            displayName = "Deutsch",
            strongLabels = listOf(
                "bestätigungscode", "bestaetigungscode", "anmeldecode", "sicherheitscode",
                "verifizierungscode", "einmalpasswort", "einmalcode", "zugangscode",
                "login-code", "logincode", "freischaltcode", "bestätigungs-code"
            ),
            actionPhrases = listOf("zum anmelden", "um sich anzumelden", "zur bestätigung"),
            copulas = listOf("lautet", "ist"),
            oldCodeMarkers = listOf("vorherig", "vorherige", "abgelaufen", "alt"),
            negativeLabels = listOf(
                "bestellnummer", "bestellung", "rechnung", "telefon", "postleitzahl",
                "sendungsnummer", "betrag", "summe", "preis", "rabatt", "gutschein", "angebot", "endet auf"
            )
        ),
        LanguageSpec(
            code = "it",
            displayName = "Italiano",
            strongLabels = listOf(
                "codice di verifica", "codice di accesso", "codice di sicurezza",
                "codice di conferma", "codice monouso", "password monouso", "codice temporaneo"
            ),
            actionPhrases = listOf("per accedere", "per verificare"),
            copulas = listOf("è", "e"),
            oldCodeMarkers = listOf("precedente", "scaduto", "vecchio"),
            negativeLabels = listOf(
                "numero d'ordine", "ordine", "fattura", "telefono", "cap",
                "spedizione", "tracciamento", "importo", "totale", "prezzo", "sconto", "coupon", "offerta"
            )
        ),
        LanguageSpec(
            code = "ru",
            displayName = "Русский",
            strongLabels = listOf(
                "код подтверждения", "код для входа", "код входа", "код безопасности",
                "код проверки", "одноразовый пароль", "одноразовый код", "код авторизации",
                "проверочный код", "временный код"
            ),
            copulas = listOf("ваш", "это"),
            oldCodeMarkers = listOf("предыдущий", "прошлый", "устарел", "истёк", "истек", "старый"),
            negativeLabels = listOf(
                "номер заказа", "заказ", "счет", "счёт", "телефон", "индекс",
                "трек", "доставка", "сумма", "итого", "цена", "скидка", "промокод", "оканчивается на"
            )
        ),
        LanguageSpec(
            code = "uk",
            displayName = "Українська",
            strongLabels = listOf(
                "код підтвердження", "код для входу", "код входу", "код безпеки",
                "код перевірки", "одноразовий пароль", "одноразовий код", "код авторизації",
                "перевірочний код", "тимчасовий код"
            ),
            copulas = listOf("ваш", "це"),
            oldCodeMarkers = listOf("попередній", "застарілий", "минув", "старий"),
            negativeLabels = listOf(
                "номер замовлення", "замовлення", "рахунок", "телефон", "індекс",
                "відстеження", "сума", "ціна", "знижка", "промокод", "закінчується на"
            )
        ),
        LanguageSpec(
            code = "pl",
            displayName = "Polski",
            strongLabels = listOf(
                "kod weryfikacyjny", "kod logowania", "kod bezpieczeństwa", "kod bezpieczenstwa",
                "kod potwierdzający", "kod potwierdzajacy", "kod dostępu", "jednorazowe hasło",
                "jednorazowy kod", "kod autoryzacyjny"
            ),
            copulas = listOf("to", "jest"),
            oldCodeMarkers = listOf("poprzedni", "wygasł", "wygasl", "stary"),
            negativeLabels = listOf(
                "numer zamówienia", "zamówienie", "zamowienie", "faktura", "telefon",
                "kod pocztowy", "przesyłka", "kwota", "cena", "rabat", "kupon", "promocja"
            )
        ),
        LanguageSpec(
            code = "nl",
            displayName = "Nederlands",
            strongLabels = listOf(
                "verificatiecode", "inlogcode", "beveiligingscode", "bevestigingscode",
                "toegangscode", "eenmalig wachtwoord", "eenmalige code"
            ),
            copulas = listOf("is"),
            oldCodeMarkers = listOf("vorige", "verlopen", "oud"),
            negativeLabels = listOf(
                "bestelnummer", "bestelling", "factuur", "telefoon", "postcode",
                "zending", "bedrag", "totaal", "prijs", "korting", "actie", "eindigend op"
            )
        ),
        LanguageSpec(
            code = "tr",
            displayName = "Türkçe",
            strongLabels = listOf(
                "doğrulama kodunuz", "dogrulama kodunuz", "doğrulama kodu", "dogrulama kodu",
                "giriş kodunuzdur", "giris kodunuzdur", "giriş kodunuz", "giriş kodu", "giris kodu",
                "güvenlik kodunuz", "güvenlik kodu", "guvenlik kodu",
                "onay kodunuz", "onay kodu", "tek kullanımlık şifre", "tek kullanımlık kod"
            ),
            copulas = listOf("dir", "dır"),
            oldCodeMarkers = listOf("önceki", "onceki", "süresi dolmuş", "eski"),
            negativeLabels = listOf(
                "sipariş numarası", "sipariş", "fatura", "telefon", "posta kodu",
                "kargo", "tutar", "toplam", "fiyat", "indirim", "kupon", "kampanya"
            )
        ),
        LanguageSpec(
            code = "ar",
            displayName = "العربية",
            strongLabels = listOf(
                "رمز التحقق", "رمز تسجيل الدخول", "رمز الدخول", "رمز الأمان", "رمز الامان",
                "رمز التأكيد", "رمز التاكيد", "كلمة المرور لمرة واحدة", "كود التحقق", "رمز التفعيل"
            ),
            copulas = listOf("هو", "الخاص بك", "الخاص بك هو"),
            oldCodeMarkers = listOf("السابق", "منتهي الصلاحية", "القديم"),
            negativeLabels = listOf(
                "رقم الطلب", "الطلب", "فاتورة", "هاتف", "جوال", "الرمز البريدي",
                "تتبع", "المبلغ", "الإجمالي", "السعر", "خصم", "كوبون", "عرض"
            )
        ),
        LanguageSpec(
            code = "fa",
            displayName = "فارسی",
            strongLabels = listOf(
                "کد تأیید", "کد تایید", "کد ورود", "کد امنیتی", "کد فعال‌سازی", "کد فعالسازی",
                "رمز یک‌بار مصرف", "رمز یکبار مصرف", "کد احراز هویت"
            ),
            copulas = listOf("شما", "شماست", "است"),
            oldCodeMarkers = listOf("قبلی", "منقضی", "قدیمی"),
            negativeLabels = listOf(
                "شماره سفارش", "سفارش", "فاکتور", "تلفن", "کد پستی",
                "رهگیری", "مبلغ", "قیمت", "تخفیف", "کوپن"
            )
        ),
        LanguageSpec(
            code = "he",
            displayName = "עברית",
            strongLabels = listOf(
                "קוד האימות", "קוד אימות", "קוד הכניסה", "קוד כניסה",
                "קוד אבטחה", "קוד אישור", "קוד חד פעמי", "סיסמה חד פעמית"
            ),
            copulas = listOf("הוא", "שלך", "שלך הוא"),
            oldCodeMarkers = listOf("הקודם", "פג תוקף", "ישן"),
            negativeLabels = listOf(
                "מספר הזמנה", "הזמנה", "חשבונית", "טלפון", "מיקוד",
                "מעקב", "סכום", "מחיר", "הנחה", "קופון", "מבצע"
            )
        ),
        LanguageSpec(
            code = "hi",
            displayName = "हिन्दी",
            strongLabels = listOf(
                "सत्यापन कोड", "लॉगिन कोड", "लॉग-इन कोड", "सुरक्षा कोड",
                "पुष्टिकरण कोड", "वन-टाइम पासवर्ड", "ओटीपी", "प्रवेश कोड"
            ),
            copulas = listOf("है", "आपका"),
            oldCodeMarkers = listOf("पिछला", "पुराना", "समाप्त"),
            negativeLabels = listOf(
                "ऑर्डर नंबर", "ऑर्डर", "चालान", "फ़ोन", "फोन", "पिन कोड", "डाक कोड",
                "ट्रैकिंग", "राशि", "मूल्य", "छूट", "कूपन"
            )
        ),
        LanguageSpec(
            code = "th",
            displayName = "ไทย",
            strongLabels = listOf(
                "รหัสยืนยัน", "รหัสเข้าสู่ระบบ", "รหัสผ่านครั้งเดียว", "รหัสความปลอดภัย",
                "รหัส otp", "รหัสผ่านใช้ครั้งเดียว", "รหัสเปิดใช้งาน"
            ),
            copulas = listOf("คือ", "ของคุณคือ", "ของคุณ"),
            oldCodeMarkers = listOf("ก่อนหน้า", "หมดอายุ", "เก่า"),
            negativeLabels = listOf(
                "หมายเลขคำสั่งซื้อ", "คำสั่งซื้อ", "ใบแจ้งหนี้", "โทรศัพท์", "รหัสไปรษณีย์",
                "ติดตาม", "ยอดเงิน", "ราคา", "ส่วนลด", "คูปอง"
            )
        ),
        LanguageSpec(
            code = "vi",
            displayName = "Tiếng Việt",
            strongLabels = listOf(
                "mã xác minh", "ma xac minh", "mã đăng nhập", "ma dang nhap",
                "mã bảo mật", "ma bao mat", "mã xác nhận", "ma xac nhan",
                "mã otp", "mật khẩu một lần", "mã truy cập"
            ),
            copulas = listOf("là", "la", "của bạn là", "của bạn"),
            oldCodeMarkers = listOf("trước đó", "cũ", "hết hạn"),
            negativeLabels = listOf(
                "mã đơn hàng", "đơn hàng", "hóa đơn", "số điện thoại", "điện thoại",
                "mã bưu điện", "vận đơn", "số tiền", "giá", "giảm giá", "khuyến mãi", "voucher"
            )
        ),
        LanguageSpec(
            code = "id",
            displayName = "Bahasa Indonesia",
            strongLabels = listOf(
                "kode verifikasi", "kode masuk", "kode keamanan", "kode konfirmasi",
                "kode login", "kode otp", "kata sandi sekali pakai", "kode akses"
            ),
            copulas = listOf("adalah", "anda adalah", "anda"),
            oldCodeMarkers = listOf("sebelumnya", "kedaluwarsa", "lama"),
            negativeLabels = listOf(
                "nomor pesanan", "pesanan", "faktur", "telepon", "kode pos",
                "resi", "pelacakan", "jumlah", "harga", "diskon", "kupon", "promo"
            )
        ),
        LanguageSpec(
            code = "ms",
            displayName = "Bahasa Melayu",
            strongLabels = listOf(
                "kod pengesahan", "kod log masuk", "kod keselamatan", "kod akses",
                "kod otp", "kata laluan sekali guna", "kod pengaktifan"
            ),
            copulas = listOf("ialah", "adalah", "anda ialah", "anda"),
            oldCodeMarkers = listOf("sebelumnya", "tamat tempoh", "lama"),
            negativeLabels = listOf(
                "nombor pesanan", "pesanan", "invois", "telefon", "poskod",
                "penjejakan", "jumlah", "harga", "diskaun", "baucar", "promosi"
            )
        ),
        LanguageSpec(
            code = "fil",
            displayName = "Filipino / Tagalog",
            strongLabels = listOf(
                "verification code", "code sa pag-login", "code sa pag login",
                "login code", "security code", "code ng kumpirmasyon",
                "kodigo ng beripikasyon", "kodigo sa pag-login", "one-time code", "otp code"
            ),
            copulas = listOf("ay", "ang iyong"),
            oldCodeMarkers = listOf("nakaraan", "luma", "nag-expire"),
            negativeLabels = listOf(
                "numero ng order", "order", "resibo", "telepono", "zip code",
                "tracking", "halaga", "presyo", "diskwento", "voucher", "promo"
            )
        ),
        LanguageSpec(
            code = "sv",
            displayName = "Svenska",
            strongLabels = listOf(
                "verifieringskod", "inloggningskod", "säkerhetskod", "sakerhetskod",
                "bekräftelsekod", "engångskod", "engångslösenord", "åtkomstkod"
            ),
            copulas = listOf("är", "ar"),
            oldCodeMarkers = listOf("tidigare", "utgången", "gammal"),
            negativeLabels = listOf(
                "ordernummer", "beställning", "faktura", "telefon", "postnummer",
                "spårning", "belopp", "pris", "rabatt", "kupong", "rea"
            )
        ),
        LanguageSpec(
            code = "cs",
            displayName = "Čeština",
            strongLabels = listOf(
                "ověřovací kód", "overovaci kod", "přihlašovací kód", "prihlasovaci kod",
                "bezpečnostní kód", "bezpecnostni kod", "potvrzovací kód", "jednorázový kód",
                "jednorázové heslo", "přístupový kód"
            ),
            copulas = listOf("je", "váš", "vas"),
            oldCodeMarkers = listOf("předchozí", "vypršel", "starý"),
            negativeLabels = listOf(
                "číslo objednávky", "objednávka", "faktura", "telefon", "psč",
                "zásilka", "částka", "cena", "sleva", "kupón"
            )
        ),
        LanguageSpec(
            code = "da",
            displayName = "Dansk",
            strongLabels = listOf(
                "bekræftelseskode", "bekraeftelseskode", "loginkode", "sikkerhedskode",
                "engangsadgangskode", "engangskode", "adgangskode", "verifikationskode"
            ),
            copulas = listOf("er"),
            oldCodeMarkers = listOf("tidligere", "udløbet", "gammel"),
            negativeLabels = listOf("ordrenummer", "ordre", "faktura", "telefon", "postnummer", "beløb", "pris", "rabat")
        ),
        LanguageSpec(
            code = "no",
            displayName = "Norsk",
            strongLabels = listOf(
                "bekreftelseskode", "innloggingskode", "sikkerhetskode", "verifiseringskode",
                "engangskode", "engangspassord", "påloggingskode"
            ),
            copulas = listOf("er"),
            oldCodeMarkers = listOf("tidligere", "utløpt", "gammel"),
            negativeLabels = listOf("ordrenummer", "bestilling", "faktura", "telefon", "postnummer", "beløp", "pris", "rabatt")
        ),
        LanguageSpec(
            code = "fi",
            displayName = "Suomi",
            strongLabels = listOf(
                "vahvistuskoodisi", "vahvistuskoodi",
                "kirjautumiskoodisi", "kirjautumiskoodi",
                "turvakoodisi", "turvakoodi",
                "kertakäyttökoodi", "kertakäyttösalasana", "tunnistuskoodi", "varmistuskoodi"
            ),
            copulas = listOf("on"),
            oldCodeMarkers = listOf("edellinen", "vanhentunut", "vanha"),
            negativeLabels = listOf("tilausnumero", "tilaus", "lasku", "puhelin", "postinumero", "summa", "hinta", "alennus")
        ),
        LanguageSpec(
            code = "el",
            displayName = "Ελληνικά",
            strongLabels = listOf(
                "κωδικός επαλήθευσης", "κωδικος επαληθευσης",
                "κωδικός σύνδεσης", "κωδικος συνδεσης",
                "κωδικός ασφαλείας", "κωδικός επιβεβαίωσης",
                "κωδικός μίας χρήσης"
            ),
            copulas = listOf("είναι", "ειναι"),
            oldCodeMarkers = listOf("προηγούμενος", "ληγμένος", "παλιός"),
            negativeLabels = listOf("αριθμός παραγγελίας", "παραγγελία", "τιμολόγιο", "τηλέφωνο", "ποσό", "τιμή", "έκπτωση")
        ),
        LanguageSpec(
            code = "ro",
            displayName = "Română",
            strongLabels = listOf(
                "cod de verificare", "codul de verificare", "cod de autentificare",
                "cod de conectare", "cod de securitate", "cod de confirmare",
                "parolă de unică folosință", "cod unic"
            ),
            copulas = listOf("este"),
            oldCodeMarkers = listOf("anterior", "expirat", "vechi"),
            negativeLabels = listOf("număr comandă", "comandă", "factură", "telefon", "cod poștal", "sumă", "preț", "reducere")
        ),
        LanguageSpec(
            code = "hu",
            displayName = "Magyar",
            strongLabels = listOf(
                "ellenőrző kód", "ellenorzo kod", "bejelentkezési kód", "bejelentkezesi kod",
                "biztonsági kód", "megerősítő kód", "egyszer használatos kód", "egyszeri jelszó"
            ),
            copulas = listOf("az", "a"),
            oldCodeMarkers = listOf("előző", "lejárt", "régi"),
            negativeLabels = listOf("rendelésszám", "rendelés", "számla", "telefon", "irányítószám", "összeg", "ár", "kedvezmény")
        ),
        LanguageSpec(
            code = "bn",
            displayName = "বাংলা",
            strongLabels = listOf(
                "যাচাইকরণ কোড", "ভেরিফিকেশন কোড", "লগইন কোড", "নিরাপত্তা কোড",
                "নিশ্চিতকরণ কোড", "ওয়ান-টাইম পাসওয়ার্ড", "ওটিপি কোড"
            ),
            copulas = listOf("হল", "হলো"),
            oldCodeMarkers = listOf("পূর্ববর্তী", "মেয়াদোত্তীর্ণ", "পুরানো"),
            negativeLabels = listOf("অর্ডার নম্বর", "অর্ডার", "ইনভয়েস", "ফোন", "ডাক কোড", "মূল্য", "ছাড়")
        )
    )

    val SUPPORTED_LANGUAGE_COUNT: Int get() = ALL.size

    /** Flattened, length-descending list of strong labels for fast deterministic scanning. */
    val STRONG_LABELS_SORTED: List<String> = ALL
        .flatMap { it.strongLabels }
        .map { it.lowercase() }
        .distinct()
        .sortedByDescending { it.length }

    /** Flattened, length-descending list of generic labels (require extra care against promo/order). */
    val GENERIC_LABELS_SORTED: List<String> = ALL
        .flatMap { it.genericLabels }
        .map { it.lowercase() }
        .distinct()
        .sortedByDescending { it.length }

    val ACTION_PHRASES_SORTED: List<String> = ALL
        .flatMap { it.actionPhrases }
        .map { it.lowercase() }
        .distinct()
        .sortedByDescending { it.length }

    val OLD_CODE_MARKERS: List<String> = ALL
        .flatMap { it.oldCodeMarkers }
        .map { it.lowercase() }
        .distinct()

    val NEGATIVE_LABELS: List<String> = ALL
        .flatMap { it.negativeLabels }
        .map { it.lowercase() }
        .distinct()
        .sortedByDescending { it.length }

    val UNAVAILABLE_MARKERS: List<String> = ALL
        .flatMap { it.unavailableMarkers }
        .map { it.lowercase() }
        .distinct()

    /** Uppercase English/common words that must never be accepted as pure-letter OTPs. */
    val PURE_LETTER_STOPWORDS: Set<String> = setOf(
        "PLEASE", "VERIFY", "IGNORE", "THANK", "THANKS", "HELLO", "CLICK", "NEVER",
        "BELOW", "ENTER", "CHECK", "ABOUT", "SHARE", "VALID", "HTTPS", "HTTP",
        "LOGIN", "LOGOUT", "RESET", "ADMIN", "ERROR", "ALERT", "NOTICE", "URGENT",
        "TODAY", "EMAIL", "PHONE", "ORDER", "TRACK", "TOTAL", "PRICE", "FALSE",
        "TRUE", "NONE", "NULL", "HTML", "BODY", "STOP", "HELP", "INFO", "NOTE",
        "CODE", "PASS", "AUTH", "SIGN", "YOUR", "FROM", "WITH", "THIS", "THAT",
        "HAVE", "WILL", "WHEN", "WHAT", "HERE", "MORE", "ONLY", "JUST", "BACK",
        "OPEN", "VIEW", "SAVE", "FREE", "SALE", "PROMO", "OFFER", "APPLY", "DEBUG",
        "TEST", "DEMO", "ALPHA", "BETA", "LOCAL", "OWNER", "AGENT", "USERS", "GUEST",
        "GROUP", "APPLE", "META", "GOOGLE", "OPENAI", "MICRO", "AZURE", "GITHUB",
        "SLACK", "STEAM", "ALWAYS", "EXPIRE", "EXPIRES", "EXPIRED", "MINUTE", "MINUTES",
        "SECOND", "SECONDS", "HOURS", "DEVICE", "BUTTON", "FOLLOW", "BEFORE", "AFTER",
        "SORRY", "YOURS", "SIMPLE", "SECURE", "ACCESS", "NUMBER", "CHANGE", "CREATE",
        "UPDATE", "DELETE", "REMOVE", "CANCEL", "SUBMIT", "RETURN", "SAFETY", "SINGLE",
        "DOUBLE", "ACTIVE", "CLOSED", "HIDDEN", "FORMAT", "DOMAIN", "SERVER", "CLIENT",
        "WINDOW", "SCREEN", "SYSTEM", "MOBILE", "LETTER", "STATUS", "FAILED", "DENIED",
        "BLOCKED", "LOCKED", "PASSED", "READY", "FIRST", "FINAL", "SHORT", "WRONG",
        "RIGHT", "GIVEN", "FOUND", "USING", "ENTERED", "SENT", "SEND", "COPY", "PASTE",
        "PRIVACY", "POLICY", "TERMS", "SUPPORT", "CONTACT", "ACCOUNT", "MESSAGE"
    )
}
