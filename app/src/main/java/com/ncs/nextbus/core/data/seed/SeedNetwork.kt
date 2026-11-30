package com.ncs.nextbus.core.data.seed

import com.ncs.nextbus.core.model.FuelType
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.UserRole

/**
 * SmartTransit Delhi-NCR **pilot sample data, for demonstration only**.
 *
 * - Stops are placed at well-known public landmarks; coordinates are approximate.
 * - Routes ("ST1" to "ST12"), timetables, fleet, registrations and staff are **fictional**. They do
 *   not describe any real DTC or cluster bus service and must not be presented as such.
 * - No third-party dataset is included, so there is no licence to attribute. See
 *   `docs/DATA_SOURCES.md` for how to import a licensed GTFS feed instead.
 *
 * Bump [VERSION] whenever this data changes so existing installs re-seed on next launch.
 */
internal object SeedNetwork {
    const val VERSION = 2

    /** Connaught Place: the fallback reference point when the device location can't be used. */
    val CITY_CENTER = GeoPoint(28.6315, 77.2167)

    /** Device locations farther than this from [CITY_CENTER] are treated as outside the pilot area. */
    const val SERVICE_RADIUS_METERS = 50_000.0

    data class SeedStop(
        val id: String,
        val name: String,
        val nameHi: String,
        val latitude: Double,
        val longitude: Double,
        val aliases: List<String> = emptyList(),
    )

    data class SeedRoute(
        val id: String,
        val number: String,
        val name: String,
        val colorArgb: Long,
        val fuelType: FuelType,
        val headwayMinutes: Int,
        val stopIds: List<String>,
    )

    data class SeedStaff(
        val id: String,
        val name: String,
        val role: UserRole,
        /** Demo-only PIN. Real deployments provision credentials through an admin process. */
        val demoPin: String,
        val phone: String,
        /** Driver accounts operate every bus on these routes. */
        val routeIds: List<String> = emptyList(),
    )

    val stops = listOf(
        SeedStop("cp", "Connaught Place", "कनॉट प्लेस", 28.6315, 77.2167, listOf("Rajiv Chowk", "CP")),
        SeedStop("janpath", "Janpath", "जनपथ", 28.6245, 77.2190),
        SeedStop("centsec", "Central Secretariat", "केंद्रीय सचिवालय", 28.6150, 77.2120),
        SeedStop("chanakya", "Chanakyapuri", "चाणक्यपुरी", 28.5970, 77.1880),
        SeedStop("dhaula", "Dhaula Kuan", "धौला कुआँ", 28.5918, 77.1615),
        SeedStop("mahipalpur", "Mahipalpur", "महिपालपुर", 28.5460, 77.1250),
        SeedStop("airport", "IGI Airport Terminal 3", "आईजीआई एयरपोर्ट टर्मिनल 3", 28.5562, 77.0870, listOf("Indira Gandhi International Airport", "T3")),
        SeedStop("jnu", "JNU", "जेएनयू", 28.5402, 77.1662, listOf("Jawaharlal Nehru University")),
        SeedStop("munirka", "Munirka", "मुनिरका", 28.5575, 77.1720),
        SeedStop("iitd", "IIT Delhi", "आईआईटी दिल्ली", 28.5450, 77.1926, listOf("IIT Gate")),
        SeedStop("hauzkhas", "Hauz Khas", "हौज़ ख़ास", 28.5433, 77.2066, listOf("Hauz Khas Village")),
        SeedStop("greenpark", "Green Park", "ग्रीन पार्क", 28.5590, 77.2065),
        SeedStop("aiims", "AIIMS", "एम्स", 28.5672, 77.2100, listOf("All India Institute of Medical Sciences", "Safdarjung Hospital")),
        SeedStop("ina", "INA Market", "आईएनए मार्केट", 28.5752, 77.2095, listOf("Dilli Haat")),
        SeedStop("khanmkt", "Khan Market", "खान मार्केट", 28.6003, 77.2270),
        SeedStop("indiagate", "India Gate", "इंडिया गेट", 28.6129, 77.2295),
        SeedStop("qutub", "Qutub Minar", "क़ुतुब मीनार", 28.5244, 77.1855, listOf("Qutab Minar", "Mehrauli")),
        SeedStop("saket", "Saket", "साकेत", 28.5245, 77.2066, listOf("Select Citywalk")),
        SeedStop("chirag", "Chirag Delhi", "चिराग दिल्ली", 28.5380, 77.2270),
        SeedStop("moolchand", "Moolchand", "मूलचंद", 28.5645, 77.2340),
        SeedStop("lajpat", "Lajpat Nagar", "लाजपत नगर", 28.5700, 77.2373),
        SeedStop("ashram", "Ashram Chowk", "आश्रम चौक", 28.5714, 77.2560),
        SeedStop("skk", "Sarai Kale Khan ISBT", "सराय काले ख़ाँ आईएसबीटी", 28.5885, 77.2585, listOf("Nizamuddin", "Hazrat Nizamuddin")),
        SeedStop("pragati", "Pragati Maidan", "प्रगति मैदान", 28.6180, 77.2460, listOf("Bharat Mandapam")),
        SeedStop("ito", "ITO", "आईटीओ", 28.6286, 77.2410),
        SeedStop("laxmi", "Laxmi Nagar", "लक्ष्मी नगर", 28.6304, 77.2773),
        SeedStop("akshardham", "Akshardham", "अक्षरधाम", 28.6127, 77.2773),
        SeedStop("mayur", "Mayur Vihar Phase 1", "मयूर विहार फेज़ 1", 28.6040, 77.2895),
        SeedStop("noida15", "Noida Sector 15", "नोएडा सेक्टर 15", 28.5850, 77.3110),
        SeedStop("noida18", "Noida Sector 18", "नोएडा सेक्टर 18", 28.5700, 77.3220, listOf("Atta Market")),
        SeedStop("botanical", "Botanical Garden", "बॉटनिकल गार्डन", 28.5641, 77.3341),
        SeedStop("noidacity", "Noida City Centre", "नोएडा सिटी सेंटर", 28.5747, 77.3560),
        SeedStop("cyber", "Cyber City", "साइबर सिटी", 28.4950, 77.0890, listOf("DLF Cyber Hub", "Gurgaon", "Gurugram")),
        SeedStop("mgroad", "MG Road, Gurugram", "एमजी रोड, गुरुग्राम", 28.4795, 77.0800, listOf("Gurgaon")),
        SeedStop("iffco", "IFFCO Chowk", "इफको चौक", 28.4720, 77.0720, listOf("Gurgaon")),
        SeedStop("huda", "Millennium City Centre", "मिलेनियम सिटी सेंटर", 28.4593, 77.0725, listOf("HUDA City Centre", "Gurgaon", "Gurugram")),
        SeedStop("jhandewalan", "Jhandewalan", "झंडेवालान", 28.6440, 77.2000),
        SeedStop("karol", "Karol Bagh", "करोल बाग", 28.6519, 77.1909),
        SeedStop("rajendra", "Rajendra Place", "राजेंद्र प्लेस", 28.6425, 77.1780),
        SeedStop("kirti", "Kirti Nagar", "कीर्ति नगर", 28.6556, 77.1505),
        SeedStop("rajouri", "Rajouri Garden", "राजौरी गार्डन", 28.6492, 77.1226),
        SeedStop("janakpuri", "Janakpuri District Centre", "जनकपुरी डिस्ट्रिक्ट सेंटर", 28.6290, 77.0810),
        SeedStop("uttam", "Uttam Nagar", "उत्तम नगर", 28.6215, 77.0560),
        SeedStop("dwarka10", "Dwarka Sector 10", "द्वारका सेक्टर 10", 28.5810, 77.0570),
        SeedStop("dwarka21", "Dwarka Sector 21", "द्वारका सेक्टर 21", 28.5522, 77.0583),
        SeedStop("ndls", "New Delhi Railway Station", "नई दिल्ली रेलवे स्टेशन", 28.6430, 77.2194, listOf("NDLS", "Paharganj")),
        SeedStop("chandni", "Chandni Chowk", "चांदनी चौक", 28.6506, 77.2303),
        SeedStop("isbtkg", "Kashmere Gate ISBT", "कश्मीरी गेट आईएसबीटी", 28.6676, 77.2283, listOf("Kashmiri Gate")),
        SeedStop("civil", "Civil Lines", "सिविल लाइंस", 28.6767, 77.2250),
        SeedStop("du", "Delhi University North Campus", "दिल्ली विश्वविद्यालय नॉर्थ कैंपस", 28.6880, 77.2100, listOf("DU", "Vishwavidyalaya")),
        SeedStop("gtb", "GTB Nagar", "जीटीबी नगर", 28.6980, 77.2070),
        SeedStop("azadpur", "Azadpur", "आज़ादपुर", 28.7075, 77.1805, listOf("Azadpur Mandi")),
        SeedStop("rohini", "Rohini West", "रोहिणी वेस्ट", 28.7150, 77.1150),
        SeedStop("pitampura", "Pitampura", "पीतमपुरा", 28.7030, 77.1320),
        SeedStop("netaji", "Netaji Subhash Place", "नेताजी सुभाष प्लेस", 28.6955, 77.1525, listOf("NSP")),
        SeedStop("punjabi", "Punjabi Bagh", "पंजाबी बाग", 28.6683, 77.1320),
        SeedStop("palam", "Palam", "पालम", 28.5890, 77.0860),
        SeedStop("redfort", "Red Fort", "लाल किला", 28.6562, 77.2410, listOf("Lal Qila")),
        SeedStop("delhigate", "Delhi Gate", "दिल्ली गेट", 28.6406, 77.2405, listOf("Daryaganj")),
        SeedStop("mandi", "Mandi House", "मंडी हाउस", 28.6258, 77.2341),
        SeedStop("shahdara", "Shahdara", "शाहदरा", 28.6735, 77.2895),
        SeedStop("preet", "Preet Vihar", "प्रीत विहार", 28.6415, 77.2950),
        SeedStop("anandvihar", "Anand Vihar ISBT", "आनंद विहार आईएसबीटी", 28.6469, 77.3159),
        SeedStop("vaishali", "Vaishali", "वैशाली", 28.6497, 77.3397, listOf("Ghaziabad")),
        SeedStop("noida62", "Noida Sector 62", "नोएडा सेक्टर 62", 28.6270, 77.3650),
        SeedStop("nehru", "Nehru Place", "नेहरू प्लेस", 28.5492, 77.2513),
        SeedStop("kalkaji", "Kalkaji Mandir", "कालकाजी मंदिर", 28.5500, 77.2590, listOf("Lotus Temple")),
        SeedStop("okhla", "Okhla Industrial Area", "ओखला औद्योगिक क्षेत्र", 28.5300, 77.2730),
        SeedStop("sarita", "Sarita Vihar", "सरिता विहार", 28.5290, 77.2880),
        SeedStop("badarpur", "Badarpur Border", "बदरपुर बॉर्डर", 28.4935, 77.3030),
        SeedStop("faridabad", "Old Faridabad", "पुराना फ़रीदाबाद", 28.4089, 77.3150, listOf("Faridabad")),
    )

    val routes = listOf(
        SeedRoute(
            "st1", "ST1", "Airport – Connaught Place", 0xFF1565C0, FuelType.ELECTRIC, 15,
            listOf("airport", "mahipalpur", "dhaula", "chanakya", "centsec", "janpath", "cp"),
        ),
        SeedRoute(
            "st2", "ST2", "University Connect", 0xFF2E7D32, FuelType.ELECTRIC, 12,
            listOf("jnu", "munirka", "iitd", "hauzkhas", "greenpark", "aiims", "ina", "khanmkt", "indiagate"),
        ),
        SeedRoute(
            "st3", "ST3", "Qutub – ITO", 0xFFD84315, FuelType.CNG, 10,
            listOf("qutub", "saket", "chirag", "moolchand", "lajpat", "ashram", "skk", "pragati", "ito"),
        ),
        SeedRoute(
            "st4", "ST4", "Noida Express", 0xFF6A1B9A, FuelType.CNG, 15,
            listOf("ito", "laxmi", "akshardham", "mayur", "noida15", "noida18", "botanical", "noidacity"),
        ),
        SeedRoute(
            "st5", "ST5", "Gurugram Corridor", 0xFF00838F, FuelType.ELECTRIC, 12,
            listOf("dhaula", "mahipalpur", "cyber", "mgroad", "iffco", "huda"),
        ),
        SeedRoute(
            "st6", "ST6", "West Delhi Line", 0xFF283593, FuelType.CNG, 15,
            listOf("cp", "jhandewalan", "karol", "rajendra", "kirti", "rajouri", "janakpuri", "uttam", "dwarka10", "dwarka21"),
        ),
        SeedRoute(
            "st7", "ST7", "North Campus Shuttle", 0xFF558B2F, FuelType.ELECTRIC, 10,
            listOf("ndls", "chandni", "isbtkg", "civil", "du", "gtb", "azadpur"),
        ),
        SeedRoute(
            "st8", "ST8", "Rohini – Dwarka Express", 0xFFAD1457, FuelType.DIESEL, 20,
            listOf("rohini", "pitampura", "netaji", "punjabi", "rajouri", "janakpuri", "palam", "dwarka21"),
        ),
        SeedRoute(
            "st9", "ST9", "Heritage Link", 0xFF8D6E63, FuelType.CNG, 12,
            listOf("isbtkg", "redfort", "delhigate", "ito", "mandi", "indiagate", "khanmkt"),
        ),
        SeedRoute(
            "st10", "ST10", "Trans-Yamuna Link", 0xFFEF6C00, FuelType.CNG, 15,
            listOf("isbtkg", "shahdara", "preet", "anandvihar", "vaishali", "noida62"),
        ),
        SeedRoute(
            "st11", "ST11", "Faridabad Connect", 0xFF4E342E, FuelType.DIESEL, 20,
            listOf("nehru", "kalkaji", "okhla", "sarita", "badarpur", "faridabad"),
        ),
        SeedRoute(
            "st12", "ST12", "Hospital – Anand Vihar", 0xFFC62828, FuelType.ELECTRIC, 15,
            listOf("aiims", "moolchand", "lajpat", "ashram", "mayur", "laxmi", "preet", "anandvihar"),
        ),
    )

    /** The bus that periodically drops off the feed, to demo stale and offline states. */
    const val UNRELIABLE_GPS_ROUTE_ID = "st8"
    const val UNRELIABLE_GPS_FLEET_INDEX = 1

    /** Fictional registration series; "DL99" is not a real Delhi RTO code. */
    const val REGISTRATION_FORMAT = "DL99 ST %04d"

    const val DEMO_DRIVER_PIN = "2468"
    const val DEMO_CONTROL_ROOM_PIN = "1357"

    private val driverNames = listOf(
        "Ramesh Yadav", "Sunita Sharma", "Mohd. Imran", "Kavita Rawat", "Harish Chand", "Neelam Gupta",
        "Arjun Mehra", "Seema Bisht", "Pradeep Kumar", "Farzana Begum", "Gurmeet Singh", "Deepak Negi",
    )

    /** Provisioned staff. Driver D1xx operates route ST(xx). Phone numbers use a non-dialable 0000 block. */
    val staff: List<SeedStaff> = routes.mapIndexed { index, route ->
        SeedStaff(
            id = "D%d".format(101 + index),
            name = driverNames[index],
            role = UserRole.DRIVER,
            demoPin = DEMO_DRIVER_PIN,
            phone = "+91 11 0000 %04d".format(1101 + index),
            routeIds = listOf(route.id),
        )
    } + listOf(
        SeedStaff("CR01", "Meera Iyer", UserRole.CONTROL_ROOM, DEMO_CONTROL_ROOM_PIN, "+91 11 0000 0901"),
        SeedStaff("CR02", "Rohit Malhotra", UserRole.CONTROL_ROOM, DEMO_CONTROL_ROOM_PIN, "+91 11 0000 0902"),
    )
}
