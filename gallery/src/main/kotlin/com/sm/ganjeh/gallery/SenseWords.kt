package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.text.SearchText

/**
 * A question as the model reads it: the word pieces of its own list (Gemma's, BPE; a lower index is an earlier
 * merge). [pieces] stand as in the model file: six special ones, the 256 bytes, then the pieces. The start and the
 * end mark are put round them by the engine.
 */
internal class SenseWords(private val pieces: List<String>) {
    private val at = HashMap<String, Int>(pieces.size * 2).apply { for (i in FIRST_PIECE until pieces.size) put(pieces[i], i) }

    /** [question] as a search query, which is how the model was taught to be asked */
    fun ids(question: String): IntArray {
        val text = (QUERY + plain(question)).replace(' ', '\u2581')
        val parts = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val n = Character.charCount(text.codePointAt(i))
            parts.add(text.substring(i, i + n))
            i += n
        }
        while (parts.size > 1) {
            var best = Int.MAX_VALUE
            var where = -1
            for (k in 0 until parts.size - 1) {
                val id = at[parts[k] + parts[k + 1]] ?: continue
                if (id < best) { best = id; where = k }
            }
            if (where < 0) break
            parts[where] = parts[where] + parts.removeAt(where + 1)
        }
        val out = ArrayList<Int>()
        for (p in parts) {
            val id = at[p]
            if (id != null) out.add(id)
            else for (b in p.replace('\u2581', ' ').toByteArray()) out.add(BYTE0 + (b.toInt() and 255))
        }
        return out.take(SenseNet.TOKENS).toIntArray()
    }

    companion object {
        private const val BYTE0 = 6
        private const val FIRST_PIECE = BYTE0 + 256
        private const val QUERY = "task: search result | query: "

        fun plain(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').trim().replace(Regex("\\s+"), " ")

        /**
         * The model knows English better than Persian, far better for some words. A question that is one known
         * Persian word (with or without a plural ending) is asked in English.
         */
        fun asked(question: String): String {
            val q = key(question)
            return english[q] ?: english[q.removeSuffix("های").removeSuffix("ها")] ?: question
        }

        /** one spelling for "لپ‌تاپ", "لپ تاپ" and "لپتاپ" */
        private fun key(s: String) = SearchText.norm(s).replace(" ", "")

        private val english: Map<String, String> by lazy {
            WORDS.split('\n').mapNotNull { line -> line.split('=').takeIf { it.size == 2 }?.let { key(it[0]) to it[1] } }.toMap()
        }

        private val WORDS = """
آدم=person
دوچرخه=bicycle
ماشین=car
خودرو=car
موتور=motorcycle
موتورسیکلت=motorcycle
هواپیما=airplane
اتوبوس=bus
قطار=train
کامیون=truck
قایق=boat
کشتی=ship
چراغ راهنمایی=traffic light
تابلو=sign
نیمکت=bench
پرنده=bird
گربه=cat
سگ=dog
اسب=horse
گوسفند=sheep
گاو=cow
فیل=elephant
خرس=bear
گورخر=zebra
زرافه=giraffe
شیر=lion
ماهی=fish
پروانه=butterfly
حیوان=animal
کوله=backpack
کوله پشتی=backpack
چتر=umbrella
کیف=bag
کیف پول=wallet
کراوات=tie
چمدان=suitcase
چمدون=suitcase
توپ=ball
بادبادک=kite
اسکیت=skateboard
بطری=bottle
لیوان=cup
فنجان=cup
فنجون=cup
چنگال=fork
چاقو=knife
قاشق=spoon
کاسه=bowl
بشقاب=plate
موز=banana
سیب=apple
ساندویچ=sandwich
پرتقال=orange fruit
هویج=carrot
پیتزا=pizza
دونات=donut
کیک=cake
شیرینی=sweets
غذا=food
میوه=fruit
سبزیجات=vegetables
قهوه=coffee
چای=tea
صندلی=chair
مبل=couch
گلدان=flower pot
گلدون=flower pot
تخت=bed
تخت خواب=bed
میز=table
توالت=toilet
تلویزیون=television
لپ تاپ=laptop
کامپیوتر=computer
موس=computer mouse
کنترل=remote control
کیبورد=keyboard
موبایل=cell phone
گوشی=smartphone
مایکروویو=microwave
فر=oven
اجاق=stove
یخچال=refrigerator
کتاب=book
ساعت=clock
قیچی=scissors
عروسک=doll
خرس عروسکی=teddy bear
سشوار=hair dryer
مسواک=toothbrush
گل=flower
درخت=tree
جنگل=forest
کوه=mountain
دریا=sea
ساحل=beach
رودخانه=river
آبشار=waterfall
دریاچه=lake
آسمان=sky
آسمون=sky
ابر=clouds
غروب=sunset
طلوع=sunrise
ماه=moon
ستاره=stars
برف=snow
باران=rain
بارون=rain
آتش=fire
آتیش=fire
پارک=park
باغ=garden
خیابان=street
خیابون=street
جاده=road
پل=bridge
شهر=city
ساختمان=building
ساختمون=building
خانه=house
خونه=house
اتاق=room
آشپزخانه=kitchen
آشپزخونه=kitchen
حمام=bathroom
حموم=bathroom
مسجد=mosque
کلیسا=church
رستوران=restaurant
مغازه=shop
مدرسه=school
بیمارستان=hospital
بچه=child
نوزاد=baby
پسر=boy
دختر=girl
مرد=man
زن=woman
خانواده=family
گروه=group of people
سلفی=selfie
صورت=face
دست=hand
عینک=glasses
لباس=clothes
کفش=shoes
کلاه=hat
تولد=birthday party
عروسی=wedding
مهمانی=party
مهمونی=party
سفر=travel
ورزش=sports
فوتبال=football
شنا=swimming
نقاشی=painting
نقشه=map
نمودار=chart
رسید=receipt
فاکتور=invoice
سند=document
نوشته=text
دست خط=handwriting
صفحه نمایش=screen
اسکرین شات=screenshot
میم=meme
کارتون=cartoon
پرچم=flag
پول=money
کارت=card
بلیط=ticket
منو=menu
شب=night
زمستان=winter
زمستون=winter
پاییز=autumn
بهار=spring season
تابستان=summer
تابستون=summer
""".trim()
    }
}
