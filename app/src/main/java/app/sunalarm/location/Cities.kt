package app.sunalarm.location

import java.text.Normalizer

data class City(val name: String, val country: String, val latitude: Double, val longitude: Double) {
    val label get() = "$name, $country"
}

/** City list that ships with the app, so choosing a place never needs a connection. */
object Cities {
    val all: List<City> by lazy {
        DATA.lines().filter { it.isNotBlank() }.map { line ->
            val (name, country, latitude, longitude) = line.trim().split('|')
            City(name, country, latitude.toDouble(), longitude.toDouble())
        }.sortedBy { it.name }
    }

    fun search(query: String): List<City> {
        val wanted = plain(query.trim().take(60))
        if (wanted.isEmpty()) return all
        val (starts, contains) = all.filter { wanted in plain(it.label) }.partition { plain(it.name).startsWith(wanted) }
        return starts + contains
    }

    /** Lower case without accents, so "Sao Paulo" finds "São Paulo". */
    private fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('ø', 'o').replace('Ø', 'o').replace('ł', 'l').replace('Ł', 'l').lowercase()

    private const val DATA = """
        Abu Dhabi|United Arab Emirates|24.45|54.38
        Abuja|Nigeria|9.06|7.50
        Accra|Ghana|5.60|-0.19
        Addis Ababa|Ethiopia|9.03|38.74
        Adelaide|Australia|-34.93|138.60
        Algiers|Algeria|36.75|3.06
        Almaty|Kazakhstan|43.24|76.89
        Amman|Jordan|31.96|35.95
        Amsterdam|Netherlands|52.37|4.90
        Anchorage|United States|61.22|-149.90
        Ankara|Türkiye|39.93|32.86
        Antananarivo|Madagascar|-18.88|47.51
        Astana|Kazakhstan|51.17|71.43
        Asunción|Paraguay|-25.26|-57.58
        Athens|Greece|37.98|23.73
        Atlanta|United States|33.75|-84.39
        Auckland|New Zealand|-36.85|174.76
        Baghdad|Iraq|33.31|44.36
        Baku|Azerbaijan|40.41|49.87
        Bangkok|Thailand|13.76|100.50
        Barcelona|Spain|41.39|2.17
        Beijing|China|39.90|116.41
        Beirut|Lebanon|33.89|35.50
        Belgrade|Serbia|44.79|20.45
        Bengaluru|India|12.97|77.59
        Bergen|Norway|60.39|5.32
        Berlin|Germany|52.52|13.41
        Bern|Switzerland|46.95|7.45
        Birmingham|United Kingdom|52.48|-1.90
        Bogotá|Colombia|4.71|-74.07
        Bordeaux|France|44.84|-0.58
        Boston|United States|42.36|-71.06
        Brasília|Brazil|-15.79|-47.88
        Bratislava|Slovakia|48.15|17.11
        Brisbane|Australia|-27.47|153.03
        Brussels|Belgium|50.85|4.35
        Bucharest|Romania|44.43|26.10
        Budapest|Hungary|47.50|19.04
        Buenos Aires|Argentina|-34.60|-58.38
        Cairo|Egypt|30.04|31.24
        Calgary|Canada|51.05|-114.07
        Cape Town|South Africa|-33.92|18.42
        Caracas|Venezuela|10.48|-66.90
        Casablanca|Morocco|33.57|-7.59
        Chengdu|China|30.57|104.07
        Chennai|India|13.08|80.27
        Chicago|United States|41.88|-87.63
        Chișinău|Moldova|47.01|28.86
        Christchurch|New Zealand|-43.53|172.64
        Colombo|Sri Lanka|6.93|79.86
        Copenhagen|Denmark|55.68|12.57
        Dakar|Senegal|14.72|-17.47
        Dallas|United States|32.78|-96.80
        Dar es Salaam|Tanzania|-6.79|39.21
        Darwin|Australia|-12.46|130.84
        Delhi|India|28.61|77.21
        Denver|United States|39.74|-104.99
        Dhaka|Bangladesh|23.81|90.41
        Dnipro|Ukraine|48.46|35.05
        Doha|Qatar|25.29|51.53
        Donetsk|Ukraine|48.02|37.80
        Dubai|United Arab Emirates|25.20|55.27
        Dublin|Ireland|53.35|-6.26
        Edinburgh|United Kingdom|55.95|-3.19
        Edmonton|Canada|53.55|-113.49
        Frankfurt|Germany|50.11|8.68
        Gdańsk|Poland|54.35|18.65
        Geneva|Switzerland|46.20|6.14
        Glasgow|United Kingdom|55.86|-4.25
        Guangzhou|China|23.13|113.26
        Guatemala City|Guatemala|14.63|-90.51
        Halifax|Canada|44.65|-63.58
        Hamburg|Germany|53.55|9.99
        Hanoi|Vietnam|21.03|105.85
        Harare|Zimbabwe|-17.83|31.05
        Havana|Cuba|23.11|-82.37
        Helsinki|Finland|60.17|24.94
        Ho Chi Minh City|Vietnam|10.82|106.63
        Hobart|Australia|-42.88|147.33
        Hong Kong|China|22.32|114.17
        Honolulu|United States|21.31|-157.86
        Houston|United States|29.76|-95.37
        Hyderabad|India|17.39|78.49
        Islamabad|Pakistan|33.68|73.05
        Istanbul|Türkiye|41.01|28.98
        Ivano-Frankivsk|Ukraine|48.92|24.71
        Jakarta|Indonesia|-6.21|106.85
        Jerusalem|Israel|31.77|35.21
        Johannesburg|South Africa|-26.20|28.05
        Kabul|Afghanistan|34.56|69.21
        Kampala|Uganda|0.35|32.58
        Karachi|Pakistan|24.86|67.00
        Kathmandu|Nepal|27.72|85.32
        Kharkiv|Ukraine|49.99|36.23
        Kherson|Ukraine|46.64|32.62
        Khartoum|Sudan|15.50|32.56
        Kingston|Jamaica|17.97|-76.79
        Kinshasa|DR Congo|-4.44|15.27
        Kolkata|India|22.57|88.36
        Kraków|Poland|50.06|19.94
        Kuala Lumpur|Malaysia|3.14|101.69
        Kuwait City|Kuwait|29.38|47.98
        Kyiv|Ukraine|50.45|30.52
        La Paz|Bolivia|-16.49|-68.12
        Lagos|Nigeria|6.52|3.38
        Lahore|Pakistan|31.52|74.36
        Leipzig|Germany|51.34|12.37
        Lima|Peru|-12.05|-77.04
        Lisbon|Portugal|38.72|-9.14
        Ljubljana|Slovenia|46.06|14.51
        London|United Kingdom|51.51|-0.13
        Longyearbyen|Norway|78.22|15.65
        Los Angeles|United States|34.05|-118.24
        Luanda|Angola|-8.84|13.23
        Lusaka|Zambia|-15.39|28.32
        Luxembourg|Luxembourg|49.61|6.13
        Lviv|Ukraine|49.84|24.03
        Lyon|France|45.76|4.84
        Madrid|Spain|40.42|-3.70
        Manchester|United Kingdom|53.48|-2.24
        Manila|Philippines|14.60|120.98
        Marseille|France|43.30|5.37
        Melbourne|Australia|-37.81|144.96
        Mexico City|Mexico|19.43|-99.13
        Miami|United States|25.76|-80.19
        Milan|Italy|45.46|9.19
        Minneapolis|United States|44.98|-93.27
        Minsk|Belarus|53.90|27.56
        Montevideo|Uruguay|-34.90|-56.16
        Montreal|Canada|45.50|-73.57
        Moscow|Russia|55.76|37.62
        Mumbai|India|19.08|72.88
        Munich|Germany|48.14|11.58
        Murmansk|Russia|68.97|33.09
        Mykolaiv|Ukraine|46.98|31.99
        Nairobi|Kenya|-1.29|36.82
        Naples|Italy|40.85|14.27
        New York|United States|40.71|-74.01
        Nicosia|Cyprus|35.19|33.38
        Nuuk|Greenland|64.18|-51.72
        Odesa|Ukraine|46.48|30.72
        Osaka|Japan|34.69|135.50
        Oslo|Norway|59.91|10.75
        Ottawa|Canada|45.42|-75.70
        Oulu|Finland|65.01|25.47
        Palermo|Italy|38.12|13.36
        Panama City|Panama|8.98|-79.52
        Paris|France|48.86|2.35
        Perth|Australia|-31.95|115.86
        Philadelphia|United States|39.95|-75.17
        Phnom Penh|Cambodia|11.56|104.92
        Phoenix|United States|33.45|-112.07
        Podgorica|Montenegro|42.44|19.26
        Poltava|Ukraine|49.59|34.55
        Porto|Portugal|41.16|-8.63
        Poznań|Poland|52.41|16.93
        Prague|Czechia|50.08|14.44
        Quito|Ecuador|-0.18|-78.47
        Reykjavik|Iceland|64.15|-21.94
        Riga|Latvia|56.95|24.11
        Rio de Janeiro|Brazil|-22.91|-43.17
        Riyadh|Saudi Arabia|24.71|46.68
        Rome|Italy|41.90|12.50
        Rotterdam|Netherlands|51.92|4.48
        Saint Petersburg|Russia|59.94|30.31
        San Diego|United States|32.72|-117.16
        San Francisco|United States|37.77|-122.42
        San José|Costa Rica|9.93|-84.08
        San Juan|Puerto Rico|18.47|-66.11
        Santiago|Chile|-33.45|-70.67
        Santo Domingo|Dominican Republic|18.49|-69.93
        São Paulo|Brazil|-23.55|-46.63
        Sarajevo|Bosnia and Herzegovina|43.86|18.41
        Seattle|United States|47.61|-122.33
        Seoul|South Korea|37.57|126.98
        Seville|Spain|37.39|-5.98
        Shanghai|China|31.23|121.47
        Singapore|Singapore|1.35|103.82
        Skopje|North Macedonia|42.00|21.43
        Sofia|Bulgaria|42.70|23.32
        Stockholm|Sweden|59.33|18.07
        Stuttgart|Germany|48.78|9.18
        Suva|Fiji|-18.14|178.44
        Sydney|Australia|-33.87|151.21
        Taipei|Taiwan|25.03|121.57
        Tallinn|Estonia|59.44|24.75
        Tashkent|Uzbekistan|41.30|69.24
        Tbilisi|Georgia|41.72|44.79
        Tehran|Iran|35.69|51.39
        Tel Aviv|Israel|32.09|34.78
        The Hague|Netherlands|52.08|4.30
        Tirana|Albania|41.33|19.82
        Tokyo|Japan|35.68|139.69
        Toronto|Canada|43.65|-79.38
        Tromsø|Norway|69.65|18.96
        Tunis|Tunisia|36.81|10.18
        Turin|Italy|45.07|7.69
        Ulaanbaatar|Mongolia|47.89|106.91
        Ushuaia|Argentina|-54.80|-68.30
        Uzhhorod|Ukraine|48.62|22.29
        Valencia|Spain|39.47|-0.38
        Valletta|Malta|35.90|14.51
        Vancouver|Canada|49.28|-123.12
        Vienna|Austria|48.21|16.37
        Vilnius|Lithuania|54.69|25.28
        Vinnytsia|Ukraine|49.23|28.47
        Vladivostok|Russia|43.12|131.89
        Warsaw|Poland|52.23|21.01
        Washington|United States|38.91|-77.04
        Wellington|New Zealand|-41.29|174.78
        Winnipeg|Canada|49.90|-97.14
        Wrocław|Poland|51.11|17.04
        Yangon|Myanmar|16.87|96.20
        Yerevan|Armenia|40.18|44.51
        Zagreb|Croatia|45.81|15.98
        Zaporizhzhia|Ukraine|47.84|35.14
        Zurich|Switzerland|47.38|8.54
    """
}
