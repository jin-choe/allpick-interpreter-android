package org.allpick.interpreter

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 100% Offline, Zero-API-Cost Native-Verified Emergency & Travel Phrasebook (50 essential phrases).
 * Guarantees crystal-clear communication even when airplane mode or dead cellular signal occurs.
 */
object EmergencyPhrasebookDialog {
    data class PhraseItem(
        val category: String,
        val translations: Map<String, String>
    ) {
        fun textFor(langCode: String): String =
            translations[langCode] ?: translations["en"] ?: translations.values.first()
    }

    val CATEGORIES: List<Pair<String, String>> = listOf(
        "basic" to "👋",
        "airport" to "✈️",
        "taxi" to "🚕",
        "food" to "🍽️",
        "hotel" to "🏨",
        "emergency" to "🏥"
    )

    val PHRASES: List<PhraseItem> = listOf(
        // Basic & Shopping (9)
        p("basic", "안녕하세요.", "Hello.", "你好。", "こんにちは。", "Здравствуйте.", "Xin chào.", "สวัสดีครับ/ค่ะ", "Hola."),
        p("basic", "감사합니다.", "Thank you very much.", "非常感谢。", "ありがとうございます。", "Большое спасибо.", "Cảm ơn rất nhiều.", "ขอบคุณมากครับ/ค่ะ", "Muchas gracias."),
        p("basic", "실례합니다.", "Excuse me.", "不好意思，请问一下。", "すみません。", "Извините, пожалуйста.", "Xin lỗi cho tôi hỏi.", "ขอโทษนะครับ/คะ", "Disculpe."),
        p("basic", "죄송합니다.", "I'm sorry.", "对不起。", "申し訳ありません。", "Простите, пожалуйста.", "Tôi xin lỗi.", "ขอโทษครับ/ค่ะ", "Lo siento."),
        p("basic", "천천히 말씀해 주세요.", "Please speak slowly.", "请说慢一点。", "ゆっくり話してください。", "Говорите, пожалуйста, медленнее.", "Xin hãy nói chậm lại.", "กรุณาพูดช้าๆ หน่อยครับ/ค่ะ", "Por favor, hable más despacio."),
        p("basic", "이거 얼마예요?", "How much is this?", "这个多少钱？", "これはいくらですか？", "Сколько это стоит?", "Cái này bao nhiêu tiền?", "อันนี้ราคาเท่าไหร่ครับ/คะ?", "¿Cuánto cuesta esto?"),
        p("basic", "카드로 결제할 수 있나요?", "Can I pay by card?", "可以刷卡吗？", "カードで払えますか？", "Можно оплатить картой?", "Tôi có thể trả bằng thẻ không?", "จ่ายด้วยบัตรได้ไหมครับ/คะ?", "¿Puedo pagar con tarjeta?"),
        p("basic", "영수증 주세요.", "Receipt, please.", "请给我发票/小票。", "レシートをください。", "Дайте, пожалуйста, чек.", "Cho tôi xin hóa đơn.", "ขอใบเสร็จด้วยครับ/ค่ะ", "El recibo, por favor."),
        p("basic", "화장실이 어디예요?", "Where is the restroom?", "洗手间在哪里？", "トイレはどこですか？", "Где находится туалет?", "Nhà vệ sinh ở đâu?", "ห้องน้ำอยู่ที่ไหนครับ/คะ?", "¿Dónde está el baño?"),

        // Airport & Transit (8)
        p("airport", "체크인 카운터가 어디인가요?", "Where is the check-in counter?", "值机柜台在哪里？", "チェックインカウンターはどこですか？", "Где стойка регистрации?", "Quầy làm thủ tục ở đâu?", "เคาน์เตอร์เช็คอินอยู่ที่ไหน?", "¿Dónde está el mostrador de facturación?"),
        p("airport", "탑승구가 어디인가요?", "Where is my boarding gate?", "登机口在哪里？", "搭乗口はどこですか？", "Где выход на посадку?", "Cổng lên máy bay ở đâu?", "ประตูขึ้นเครื่องอยู่ที่ไหน?", "¿Dónde está la puerta de embarque?"),
        p("airport", "여행 목적으로 왔습니다.", "I am here for sightseeing.", "我是来旅游的。", "観光で来ました。", "Я приехал(а) как турист.", "Tôi đến đây để du lịch.", "มาท่องเที่ยวครับ/ค่ะ", "Vengo de turismo."),
        p("airport", "출장으로 왔습니다.", "I am here on business.", "我是来出差的。", "出張で来ました。", "Я приехал(а) в командировку.", "Tôi đến đây công tác.", "มาทำงาน/ติดต่อธุรกิจครับ/ค่ะ", "Estoy aquí por negocios."),
        p("airport", "수하물 찾는 곳이 어디인가요?", "Where is baggage claim?", "行李提取处在哪里？", "手荷物受取所はどこですか？", "Где выдача багажа?", "Khu nhận hành lý ở đâu?", "รับกระเป๋าตรงไหนครับ/คะ?", "¿Dónde se recoge el equipaje?"),
        p("airport", "제 짐이 안 나왔어요.", "My luggage did not arrive.", "我的行李没有出来。", "荷物が出てきません。", "Мой багаж не прибыл.", "Hành lý của tôi bị thất lạc.", "กระเป๋าของฉันไม่มาครับ/ค่ะ", "Mi equipaje no llegó."),
        p("airport", "유심/와이파이 살 수 있는 곳이 어디인가요?", "Where can I buy a SIM card?", "哪里可以买电话卡？", "SIMカードはどこで買えますか？", "Где можно купить SIM-карту?", "Tôi có thể mua SIM ở đâu?", "ซื้อซิมการ์ดได้ที่ไหนครับ/คะ?", "¿Dónde puedo comprar una tarjeta SIM?"),
        p("airport", "환전소가 어디인가요?", "Where is the currency exchange?", "哪里可以换钱？", "両替所はどこですか？", "Где обмен валюты?", "Quầy đổi tiền ở đâu?", "ร้านแลกเงินอยู่ที่ไหนครับ/คะ?", "¿Dónde está la casa de cambio?"),

        // Taxi & Directions (8)
        p("taxi", "이 주소로 가 주세요.", "Please take me to this address.", "请带我去这个地址。", "この住所までお願いします。", "Отвезите меня, пожалуйста, по этому адресу.", "Xin đưa tôi đến địa chỉ này.", "กรุณาไปส่งที่อยู่ตามนี้ครับ/ค่ะ", "Por favor, lléveme a esta dirección."),
        p("taxi", "공항으로 가 주세요.", "Please take me to the airport.", "请去机场。", "空港までお願いします。", "В аэропорт, пожалуйста.", "Xin đưa tôi ra sân bay.", "ไปสนามบินครับ/ค่ะ", "Al aeropuerto, por favor."),
        p("taxi", "여기서 세워 주세요.", "Please stop right here.", "请在这里停一下。", "ここで降ろしてください。", "Остановите, пожалуйста, здесь.", "Cho tôi dừng ở đây.", "จอดตรงนี้ได้เลยครับ/ค่ะ", "Pare aquí, por favor."),
        p("taxi", "시간이 얼마나 걸리나요?", "How long does it take?", "大概要多久？", "どのくらい時間がかかりますか？", "Сколько времени это займёт?", "Mất khoảng bao lâu?", "ใช้เวลานานเท่าไหร่ครับ/คะ?", "¿Cuánto tiempo tarda?"),
        p("taxi", "요금이 얼마쯤 나올까요?", "About how much is the fare?", "车费大概多少钱？", "料金はいくらくらいですか？", "Сколько примерно будет стоить поездка?", "Giá cước khoảng bao nhiêu?", "ค่าโดยสารประมาณเท่าไหร่ครับ/คะ?", "¿Cuánto cuesta aproximadamente?"),
        p("taxi", "가장 가까운 지하철역이 어디예요?", "Where is the nearest subway station?", "最近的地铁站在哪里？", "一番近い地下鉄の駅はどこですか？", "Где ближайшая станция метро?", "Ga tàu điện ngầm gần nhất ở đâu?", "สถานีรถไฟฟ้าที่ใกล้ที่สุดอยู่ที่ไหน?", "¿Dónde está la estación de metro más cercana?"),
        p("taxi", "이 지도를 보고 알려주세요.", "Could you show me on this map?", "可以在地图上指给我看吗？", "この地図で教えていただけますか？", "Покажите, пожалуйста, на этой карте.", "Bạn chỉ giúp tôi trên bản đồ nhé?", "ช่วยชี้ในแผนที่ให้หน่อยได้ไหมครับ/คะ?", "¿Puede señalarlo en este mapa?"),
        p("taxi", "잠시만 기다려 주세요.", "Please wait a moment.", "请稍等一下。", "少し待ってください。", "Подождите, пожалуйста, минутку.", "Xin chờ tôi một chút.", "กรุณารอสักครู่ครับ/ค่ะ", "Espere un momento, por favor."),

        // Restaurant & Food (9)
        p("food", "메뉴판 좀 주세요.", "Menu, please.", "请给我菜单。", "メニューをお願いします。", "Меню, пожалуйста.", "Cho tôi xem thực đơn.", "ขอเมนูหน่อยครับ/ค่ะ", "La carta, por favor."),
        p("food", "두 명입니다.", "A table for two, please.", "两位。", "2人です。", "Столик на двоих, пожалуйста.", "Cho bàn hai người.", "มา 2 คนครับ/ค่ะ", "Mesa para dos, por favor."),
        p("food", "가장 인기 있는 메뉴가 뭐예요?", "What is your most popular dish?", "这里最受欢迎的菜是什么？", "一番人気のメニューは何ですか？", "Какое у вас самое популярное блюдо?", "Món nào ngon nhất ở đây?", "เมนูไหนขายดีที่สุดครับ/คะ?", "¿Cuál es el plato más popular?"),
        p("food", "맵지 않게 해 주세요.", "Please make it not spicy.", "请不要放辣。", "辛くしないでください。", "Пожалуйста, не острое.", "Xin đừng làm cay.", "ไม่เอาเผ็ดนะครับ/คะ", "Sin picante, por favor."),
        p("food", "고수는 빼 주세요.", "No cilantro/coriander, please.", "请不要放香菜。", "パクチー抜きでお願いします。", "Без кинзы, пожалуйста.", "Đừng cho rau mùi nhé.", "ไม่ใส่ผักชีนะครับ/คะ", "Sin cilantro, por favor."),
        p("food", "저는 견과류 알레르기가 있어요.", "I have a nut allergy.", "我对坚果过敏。", "ナッツアレルギーがあります。", "У меня аллергия на орехи.", "Tôi bị dị ứng với các loại hạt.", "ฉันแพ้ถั่วครับ/ค่ะ", "Soy alérgico a los frutos secos."),
        p("food", "물 좀 주세요.", "Water, please.", "请给我一杯水。", "お水をください。", "Воды, пожалуйста.", "Cho tôi xin nước lọc.", "ขอน้ำเปล่าด้วยครับ/ค่ะ", "Agua, por favor."),
        p("food", "포장해 주세요.", "To go / takeaway, please.", "请打包。", "テイクアウトでお願いします。", "С собой, пожалуйста.", "Cho tôi mang về.", "ห่อกลับบ้านครับ/ค่ะ", "Para llevar, por favor."),
        p("food", "계산서 주세요.", "Check / bill, please.", "请结账。", "お会計をお願いします。", "Счёт, пожалуйста.", "Tính tiền giúp tôi.", "เช็คบิลด้วยครับ/ค่ะ", "La cuenta, por favor."),

        // Hotel & Stay (7)
        p("hotel", "체크인하고 싶습니다. 예약했습니다.", "I'd like to check in. I have a reservation.", "我要办理入住，我有预订。", "チェックインをお願いします。予約しています。", "Я хочу заселиться, у меня есть бронь.", "Tôi muốn nhận phòng, tôi đã đặt trước.", "ขอเช็คอินครับ/ค่ะ จองไว้แล้ว", "Quiero hacer el check-in. Tengo reserva."),
        p("hotel", "체크아웃할게요.", "I'd like to check out.", "我要退房。", "チェックアウトをお願いします。", "Я хочу выехать из номера.", "Tôi muốn trả phòng.", "ขอเช็คเอาท์ครับ/ค่ะ", "Quiero hacer el check-out."),
        p("hotel", "짐을 잠깐 맡길 수 있나요?", "Can you store my luggage?", "可以寄存一下行李吗？", "荷物を預かってもらえますか？", "Можно оставить багаж на хранение?", "Tôi có thể gửi hành lý ở đây không?", "ฝากกระเป๋าไว้ก่อนได้ไหมครับ/คะ?", "¿Pueden guardar mi equipaje?"),
        p("hotel", "와이파이 비밀번호가 뭔가요?", "What is the Wi-Fi password?", "Wi-Fi密码是多少？", "Wi-Fiのパスワードは何ですか？", "Какой пароль от Wi-Fi?", "Mật khẩu Wi-Fi là gì?", "รหัสไวไฟคืออะไรครับ/คะ?", "¿Cuál es la contraseña del Wi-Fi?"),
        p("hotel", "방 키를 안에 두고 문을 닫았어요.", "I locked my key inside the room.", "我把房卡忘在房间里了。", "部屋に鍵を置いたまま閉めてしまいました。", "Я забыл(а) ключ внутри номера.", "Tôi để quên chìa khóa trong phòng rồi.", "ลืมกุญแจไว้ในห้องครับ/ค่ะ", "Dejé la llave dentro de la habitación."),
        p("hotel", "수건 좀 더 주실 수 있나요?", "Could I have extra towels?", "可以多给几条毛巾吗？", "タオルをもう少しいただけますか？", "Можно ещё полотенец, пожалуйста?", "Cho tôi xin thêm khăn tắm nhé.", "ขอผ้าเช็ดตัวเพิ่มหน่อยได้ไหมครับ/คะ?", "¿Podría darme más toallas?"),
        p("hotel", "택시 좀 불러 주시겠어요?", "Could you call a taxi for me?", "能帮我叫辆出租车吗？", "タクシーを呼んでいただけますか？", "Не могли бы вы вызвать такси?", "Bạn gọi giúp tôi một chiếc taxi nhé?", "ช่วยเรียกแท็กซี่ให้หน่อยได้ไหมครับ/คะ?", "¿Puede llamarme un taxi?"),

        // Hospital & Emergency (9)
        p("emergency", "도와주세요!", "Please help me!", "请帮帮我！", "助けてください！", "Помогите, пожалуйста!", "Xin hãy giúp tôi!", "ช่วยด้วยครับ/ค่ะ!", "¡Ayúdeme, por favor!"),
        p("emergency", "경찰을 불러 주세요.", "Please call the police.", "请帮我报警。", "警察を呼んでください。", "Вызовите полицию, пожалуйста.", "Xin hãy gọi cảnh sát.", "กรุณาโทรแจ้งตำรวจให้หน่อย", "Por favor, llame a la policía."),
        p("emergency", "구급차를 불러 주세요.", "Please call an ambulance.", "请叫救护车！", "救急車を呼んでください！", "Вызовите скорую помощь!", "Xin hãy gọi xe cấp cứu!", "กรุณาเรียกรถพยาบาลให้หน่อย!", "¡Llame a una ambulancia, por favor!"),
        p("emergency", "여권을 잃어버렸어요.", "I lost my passport.", "我的护照丢了。", "パスポートをなくしました。", "Я потерял(а) паспорт.", "Tôi bị mất hộ chiếu rồi.", "ฉันทำพาสปอร์ตหายครับ/ค่ะ", "Perdí mi pasaporte."),
        p("emergency", "지갑을 잃어버렸어요.", "I lost my wallet.", "我的钱包丢了。", "財布をなくしました。", "Я потерял(а) кошелёк.", "Tôi bị mất ví rồi.", "ฉันทำกระเป๋าสตางค์หายครับ/ค่ะ", "Perdí mi cartera."),
        p("emergency", "근처에 병원이 어디 있나요?", "Where is the nearest hospital?", "最近的医院在哪里？", "一番近い病院はどこですか？", "Где ближайшая больница?", "Bệnh viện gần nhất ở đâu?", "โรงพยาบาลที่ใกล้ที่สุดอยู่ที่ไหน?", "¿Dónde está el hospital más cercano?"),
        p("emergency", "배가 너무 아파요.", "I have a bad stomachache.", "我肚子很痛。", "お腹がとても痛いです。", "У меня сильно болит живот.", "Tôi bị đau bụng rất nhiều.", "ฉันปวดท้องมากครับ/ค่ะ", "Me duele mucho el estómago."),
        p("emergency", "열이 나고 머리가 아파요.", "I have a fever and a headache.", "我发烧而且头痛。", "熱があって頭が痛いです。", "У меня температура и болит голова.", "Tôi bị sốt và đau đầu.", "ฉันมีไข้และปวดหัวครับ/ค่ะ", "Tengo fiebre y dolor de cabeza."),
        p("emergency", "대사관에 연락해 주세요.", "Please contact my embassy.", "请联系我国大使馆。", "大使館に連絡してください。", "Пожалуйста, свяжитесь с моим посольством.", "Xin hãy liên hệ với đại sứ quán.", "กรุณาติดต่อสถานทูตให้หน่อยครับ/ค่ะ", "Por favor, contacte a mi embajada.")
    )

    private fun p(
        cat: String,
        ko: String,
        en: String,
        zh: String,
        ja: String,
        ru: String,
        vi: String,
        th: String,
        es: String
    ) = PhraseItem(
        category = cat,
        translations = mapOf(
            "ko" to ko,
            "en" to en,
            "zh" to zh,
            "ja" to ja,
            "ru" to ru,
            "vi" to vi,
            "th" to th,
            "es" to es
        )
    )

    fun show(
        activity: Activity,
        sourceLang: SupportedLanguage,
        targetLang: SupportedLanguage,
        uiLangCode: String,
        onSpeak: (text: String, lang: SupportedLanguage, rate: Float) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var selectedCategory = "basic"

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }

        val noteTv = TextView(activity).apply {
            text = activity.getString(
                R.string.phrasebook_subtitle,
                sourceLang.displayShort(uiLangCode),
                targetLang.displayShort(uiLangCode)
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 0, 0, dp(8))
        }
        container.addView(noteTv)

        val tabScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        tabScroll.addView(tabRow)
        container.addView(tabScroll)

        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(360)
            )
        }
        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        listScroll.addView(listBox)
        container.addView(listScroll)

        val categoryLabels = mapOf(
            "basic" to activity.getString(R.string.cat_basic),
            "airport" to activity.getString(R.string.cat_airport),
            "taxi" to activity.getString(R.string.cat_taxi),
            "food" to activity.getString(R.string.cat_food),
            "hotel" to activity.getString(R.string.cat_hotel),
            "emergency" to activity.getString(R.string.cat_emergency)
        )

        fun renderList() {
            listBox.removeAllViews()
            val filtered = PHRASES.filter { it.category == selectedCategory }
            for (item in filtered) {
                val srcText = item.textFor(sourceLang.code)
                val dstText = item.textFor(targetLang.code)

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F8FAFC"))
                        setStroke(dp(1), Color.parseColor("#E2E8F0"))
                        cornerRadius = dp(12).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    setOnClickListener { onSpeak(dstText, targetLang, 1.0f) }
                }

                val srcTv = TextView(activity).apply {
                    text = "${sourceLang.flag} $srcText"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(Color.parseColor("#64748B"))
                }
                card.addView(srcTv)

                val dstTv = TextView(activity).apply {
                    text = "${targetLang.flag} $dstText"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#0F172A"))
                    setPadding(0, dp(3), 0, dp(6))
                }
                card.addView(dstTv)

                val actions = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }

                fun actionChip(label: String, bgHex: String, onClick: () -> Unit): TextView {
                    return TextView(activity).apply {
                        text = label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor(bgHex))
                            cornerRadius = dp(99).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(6) }
                        setOnClickListener { onClick() }
                    }
                }

                actions.addView(actionChip("🔊", "#2563EB") { onSpeak(dstText, targetLang, 1.0f) })
                actions.addView(actionChip("🐢 0.7x", "#059669") { onSpeak(dstText, targetLang, 0.7f) })
                actions.addView(actionChip("🔍", "#334155") {
                    FullscreenCardDialog.show(
                        activity = activity,
                        langLabel = targetLang.displayShort(uiLangCode),
                        translatedText = dstText,
                        originalText = srcText,
                        onSpeakNormal = { onSpeak(dstText, targetLang, 1.0f) },
                        onSpeakSlow = { onSpeak(dstText, targetLang, 0.7f) }
                    )
                })
                card.addView(actions)
                listBox.addView(card)
            }
        }

        fun renderTabs() {
            tabRow.removeAllViews()
            for ((key, emoji) in CATEGORIES) {
                val active = key == selectedCategory
                val chip = TextView(activity).apply {
                    text = "$emoji ${categoryLabels[key] ?: key}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (active) Color.WHITE else Color.parseColor("#334155"))
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = GradientDrawable().apply {
                        setColor(if (active) Color.parseColor("#2563EB") else Color.parseColor("#E2E8F0"))
                        cornerRadius = dp(99).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        selectedCategory = key
                        renderTabs()
                        renderList()
                    }
                }
                tabRow.addView(chip)
            }
        }

        renderTabs()
        renderList()

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.phrasebook_title)
            .setView(container)
            .setPositiveButton(R.string.btn_close, null)
            .show()
    }
}
