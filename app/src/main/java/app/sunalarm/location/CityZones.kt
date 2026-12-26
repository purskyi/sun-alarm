package app.sunalarm.location

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Time zones for the city list, so that world clocks need no connection. The rules themselves come from Android. */
object CityZones {
    /** Null when this phone does not know the zone. */
    fun of(city: City): ZoneId? = runCatching { ZoneId.of(id(city)) }.getOrNull()

    fun id(city: City): String? = byCity["${city.name}|${city.country}"] ?: byCountry[city.country]

    /** How far the clocks at [there] are ahead of those [here], in minutes. */
    fun minutesAhead(now: Instant, here: ZoneId, there: ZoneId): Int =
        (there.rules.getOffset(now).totalSeconds - here.rules.getOffset(now).totalSeconds) / 60

    /** 1 when it is already tomorrow at [there], -1 when it is still yesterday. */
    fun daysAhead(now: Instant, here: ZoneId, there: ZoneId): Int {
        fun date(zone: ZoneId): LocalDate = now.atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(date(here), date(there)).toInt()
    }

    private fun table(text: String): Map<String, String> =
        text.lines().filter { it.isNotBlank() }.associate { it.trim().substringBeforeLast('|') to it.substringAfterLast('|').trim() }

    /** Cities in countries with more than one time zone. */
    private val byCity by lazy {
        table(
            """
            Buenos Aires|Argentina|America/Argentina/Buenos_Aires
            Ushuaia|Argentina|America/Argentina/Ushuaia
            Adelaide|Australia|Australia/Adelaide
            Brisbane|Australia|Australia/Brisbane
            Darwin|Australia|Australia/Darwin
            Hobart|Australia|Australia/Hobart
            Melbourne|Australia|Australia/Melbourne
            Perth|Australia|Australia/Perth
            Sydney|Australia|Australia/Sydney
            Brasília|Brazil|America/Sao_Paulo
            Rio de Janeiro|Brazil|America/Sao_Paulo
            São Paulo|Brazil|America/Sao_Paulo
            Calgary|Canada|America/Edmonton
            Edmonton|Canada|America/Edmonton
            Halifax|Canada|America/Halifax
            Montreal|Canada|America/Toronto
            Ottawa|Canada|America/Toronto
            Toronto|Canada|America/Toronto
            Vancouver|Canada|America/Vancouver
            Winnipeg|Canada|America/Winnipeg
            Santiago|Chile|America/Santiago
            Hong Kong|China|Asia/Hong_Kong
            Kinshasa|DR Congo|Africa/Kinshasa
            Nuuk|Greenland|America/Godthab
            Jakarta|Indonesia|Asia/Jakarta
            Almaty|Kazakhstan|Asia/Almaty
            Astana|Kazakhstan|Asia/Almaty
            Mexico City|Mexico|America/Mexico_City
            Ulaanbaatar|Mongolia|Asia/Ulaanbaatar
            Moscow|Russia|Europe/Moscow
            Murmansk|Russia|Europe/Moscow
            Saint Petersburg|Russia|Europe/Moscow
            Vladivostok|Russia|Asia/Vladivostok
            Anchorage|United States|America/Anchorage
            Atlanta|United States|America/New_York
            Boston|United States|America/New_York
            Chicago|United States|America/Chicago
            Dallas|United States|America/Chicago
            Denver|United States|America/Denver
            Honolulu|United States|Pacific/Honolulu
            Houston|United States|America/Chicago
            Los Angeles|United States|America/Los_Angeles
            Miami|United States|America/New_York
            Minneapolis|United States|America/Chicago
            New York|United States|America/New_York
            Philadelphia|United States|America/New_York
            Phoenix|United States|America/Phoenix
            San Diego|United States|America/Los_Angeles
            San Francisco|United States|America/Los_Angeles
            Seattle|United States|America/Los_Angeles
            Washington|United States|America/New_York
            """,
        )
    }

    /** Older names such as Europe/Kiev are used on purpose: every Android version from 13 on knows them. */
    private val byCountry by lazy {
        table(
            """
            Afghanistan|Asia/Kabul
            Albania|Europe/Tirane
            Algeria|Africa/Algiers
            Angola|Africa/Luanda
            Armenia|Asia/Yerevan
            Austria|Europe/Vienna
            Azerbaijan|Asia/Baku
            Bangladesh|Asia/Dhaka
            Belarus|Europe/Minsk
            Belgium|Europe/Brussels
            Bolivia|America/La_Paz
            Bosnia and Herzegovina|Europe/Sarajevo
            Bulgaria|Europe/Sofia
            Cambodia|Asia/Phnom_Penh
            China|Asia/Shanghai
            Colombia|America/Bogota
            Costa Rica|America/Costa_Rica
            Croatia|Europe/Zagreb
            Cuba|America/Havana
            Cyprus|Asia/Nicosia
            Czechia|Europe/Prague
            Denmark|Europe/Copenhagen
            Dominican Republic|America/Santo_Domingo
            Ecuador|America/Guayaquil
            Egypt|Africa/Cairo
            Estonia|Europe/Tallinn
            Ethiopia|Africa/Addis_Ababa
            Fiji|Pacific/Fiji
            Finland|Europe/Helsinki
            France|Europe/Paris
            Georgia|Asia/Tbilisi
            Germany|Europe/Berlin
            Ghana|Africa/Accra
            Greece|Europe/Athens
            Guatemala|America/Guatemala
            Hungary|Europe/Budapest
            Iceland|Atlantic/Reykjavik
            India|Asia/Kolkata
            Iran|Asia/Tehran
            Iraq|Asia/Baghdad
            Ireland|Europe/Dublin
            Israel|Asia/Jerusalem
            Italy|Europe/Rome
            Jamaica|America/Jamaica
            Japan|Asia/Tokyo
            Jordan|Asia/Amman
            Kenya|Africa/Nairobi
            Kuwait|Asia/Kuwait
            Latvia|Europe/Riga
            Lebanon|Asia/Beirut
            Lithuania|Europe/Vilnius
            Luxembourg|Europe/Luxembourg
            Madagascar|Indian/Antananarivo
            Malaysia|Asia/Kuala_Lumpur
            Malta|Europe/Malta
            Moldova|Europe/Chisinau
            Montenegro|Europe/Podgorica
            Morocco|Africa/Casablanca
            Myanmar|Asia/Yangon
            Nepal|Asia/Kathmandu
            Netherlands|Europe/Amsterdam
            New Zealand|Pacific/Auckland
            Nigeria|Africa/Lagos
            North Macedonia|Europe/Skopje
            Norway|Europe/Oslo
            Pakistan|Asia/Karachi
            Panama|America/Panama
            Paraguay|America/Asuncion
            Peru|America/Lima
            Philippines|Asia/Manila
            Poland|Europe/Warsaw
            Portugal|Europe/Lisbon
            Puerto Rico|America/Puerto_Rico
            Qatar|Asia/Qatar
            Romania|Europe/Bucharest
            Saudi Arabia|Asia/Riyadh
            Senegal|Africa/Dakar
            Serbia|Europe/Belgrade
            Singapore|Asia/Singapore
            Slovakia|Europe/Bratislava
            Slovenia|Europe/Ljubljana
            South Africa|Africa/Johannesburg
            South Korea|Asia/Seoul
            Spain|Europe/Madrid
            Sri Lanka|Asia/Colombo
            Sudan|Africa/Khartoum
            Sweden|Europe/Stockholm
            Switzerland|Europe/Zurich
            Taiwan|Asia/Taipei
            Tanzania|Africa/Dar_es_Salaam
            Thailand|Asia/Bangkok
            Tunisia|Africa/Tunis
            Türkiye|Europe/Istanbul
            Uganda|Africa/Kampala
            Ukraine|Europe/Kiev
            United Arab Emirates|Asia/Dubai
            United Kingdom|Europe/London
            Uruguay|America/Montevideo
            Uzbekistan|Asia/Tashkent
            Venezuela|America/Caracas
            Vietnam|Asia/Ho_Chi_Minh
            Zambia|Africa/Lusaka
            Zimbabwe|Africa/Harare
            """,
        )
    }
}
