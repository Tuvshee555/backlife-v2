package com.backlife.feed.blocker

/**
 * Topics that are closed on YouTube whatever tab they are reached from: football and
 * basketball, and gaming of every kind except chess.
 *
 * It goes by words in the video's title, its channel's name and what is typed into search.
 * A video that names none of them gets through; that is the limit of matching by words on
 * the phone. (The computer's extension can also read a video's own tags and category.)
 *
 * The lists live in tools/topics.py, which writes them here, into the browser extension and
 * into the computer's watcher, so the three stay alike.
 */
object Topics {
    // >>> lists (written by tools/topics.py; do not edit here)
    internal val SPORTS = Regex("\\b(football|footballers?|soccer|futbol|premier league|champions league|europa league|la ?liga|serie a|bundesliga|ligue 1|uefa|fifa|world cup|euro 20[0-9][0-9]|copa america|ballon d'?or|el clasico|match highlights|full game highlights|all goals(?! (you|i|we|for|in life))|goals and highlights|transfer news|messi|ronaldo|cristiano|neymar|mbappe|haaland|bellingham(?!,? (washington|wa))|vinicius(?! de moraes)|lamine yamal|mo salah|de bruyne|harry kane|lewandowski|modric|benzema|zidane|maradona|guardiola|mourinho|klopp|ancelotti|real madrid|fc barcelona|barca|manchester united|man united|man utd|manchester city|man city|liverpool fc|arsenal fc|chelsea fc|tottenham|bayern(?! reise)|psg|juventus|inter milan|ac milan|atletico madrid|dortmund(?! christmas)|nfl|super bowl|(?<!starship )(?<!rover )touchdowns?(?! on (mars|the moon))|quarterbacks?|basketball|nba|wnba|euroleague|fiba|march madness|slam dunk|(?<!nike )(?<!sb )dunks?(?! (low|high|cleaning))|lebron|steph(en)? curry|kobe bryant|michael jordan|giannis|jokic|doncic|kevin durant|wembanyama|lakers|celtics|knicks|golden state warriors|chicago bulls)\\b|\\u0445\\u04e9\\u043b ?\\u0431\\u04e9\\u043c\\u0431\\u04e9\\u0433|\\u0441\\u0430\\u0433\\u0441\\u0430\\u043d ?\\u0431\\u04e9\\u043c\\u0431\\u04e9\\u0433|\\u043c\\u0435\\u0441\\u0441\\u0438|\\u0440\\u043e\\u043d\\u0430\\u043b\\u0434\\u043e")
    internal val CHESS = Regex("\\b(chess|lichess|gothamchess|chessbrah|carlsen|hikaru|levy rozman|gukesh|praggnanandhaa|pragg|nepomniachtchi|firouzja|caruana|kasparov|bobby fischer|stockfish|sicilian defen[cs]e|queen'?s gambit|king'?s indian|caro[- ]kann|london system|en passant|agadmator|naroditsky|anna cramling|botez|eric rosen)\\b")
    internal val GAMING = Regex("\\b(gameplay|gaming|gamers?|esports|e-sports|speedruns?|(?<!paper )streamers?(?! api)|twitch (clips?|streams?|streamers?)|video games?|pc games?|mobile games?|battle royale|playstation|ps[45]( ?pro)?|xbox|nintendo|cs ?go|cs:go|cs2(?! (lecture|exam|homework|midterm))|cs 1\\.6|counter[- ]?strike|standoff 2|faceit|hltv|esea|(?<!stable )(?<!indian )matchmaking(?! algorithm)|awp|awper|wallbang|no[- ]?scope|frag ?movie|crosshair(?! cursor)|global elite|(?<!coachella )(?<!festival )lineups|eco round|pistol round|1v[2-5]|s1mple|zywoo|m0nesy|monesy|ropz|dev1ce|b1t|aleksib|karrigan|twistzz|elige(?! (bien|tu|un|una|el|la|lo|que))|stewie2k|coldzera|kennys|olofmeister|sh1ro|ax1le|xantares|woxic|hooxi|dupreeh|xyp9x|gla1ve|mezii|flamez|spinx|torzsi|xertion|siuhy|jimpphat|brollan|w0nderful|zont1x|magixx|donk|techno4k|senzu|mzinho|natus vincere|navi(?! mumbai)|faze clan|g2 esports|team vitality|astralis|mousesports|mouz|(?<!build )(?<!building )(?<!the )team spirit(?! (at|in|building|activities|activity|games))|virtus\\.?pro|team liquid|fnatic|ninjas in pyjamas|eternal fire|mongolz|(?<!aws )cloud9(?! (ide|tutorial))|furia esports|esl pro league|esl one|iem (katowice|cologne|rio|dallas|chengdu|sydney)|intel extreme masters|blast premier|pgl|valorant|vct|tenz|aspas|demon1|derke|zekken|f0rsaken|sinatraa|kyedae|shahzam|paper rex|100 thieves|evil geniuses|karmine corp|team heretics|fortnite|minecraft|roblox|gta ?([3-6]|v|vi|iv)|gta(?! (housing|real estate|condo))|pubg|(?<!smoke[- ])free fire(?! pit)|mobile legends|mlbb|dota ?2?|league of legends|lol esports|wild rift|honor of kings|call of duty|warzone 2|cod mobile|codm|apex legends|overwatch|rainbow six|rocket league|genshin|honkai|wuthering waves|zenless|elden ring|dark souls|sekiro|bloodborne|god of war|the last of us|red dead|rdr2|cyberpunk 2077|witcher 3|skyrim|zelda(?! fitzgerald)|pokemon|tekken|street fighter|mortal kombat|smash bros|world of warcraft|hearthstone|(?<!lamborghini )diablo|starcraft|age of empires|cities skylines|sims 4|tarkov|dayz|battlefield(?! (medicine|tactics|surgery|surgeon|history|tour))|destiny 2|path of exile|baldur'?s gate|hogwarts legacy|palworld|lethal company|helldivers|marvel rivals|deadlock(?! (in|and|or|prevention|avoidance|detection|problem|handling|recovery))|terraria|stardew|hollow knight|silksong|black myth|fall guys|ea ?fc|ea sports fc|fc ?2[4-9]|fifa ?2[0-9]|ultimate team|efootball|nba ?2k ?[0-9]*|clash royale|clash of clans|brawl stars)\\b|\\u043a\\u0438\\u0431\\u0435\\u0440 ?\\u0441\\u043f\\u043e\\u0440\\u0442|\\u043f\\u0430\\u0431\\u0433|\\u0432\\u0438\\u0434\\u0435\\u043e \\u0442\\u043e\\u0433\\u043b\\u043e\\u043e\\u043c")
    // <<< lists

    /** Is this about chess? Chess is allowed, and excuses a video from the gaming list. */
    fun isChess(text: String): Boolean = CHESS.containsMatchIn(plain(text))

    private val ACCENTS = Regex("\\p{Mn}+")
    private val QUOTES = Regex("[\u2018\u2019]")
    private val WORLD_CUP = Regex("\\bworld cup\\b")

    /** Without accents and curly quotes: a title may spell a name either way. */
    private fun plain(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD).replace(ACCENTS, "").replace(QUOTES, "'").lowercase()

    /** "sports", "gaming" or null. */
    fun banned(text: String): String? {
        val t = plain(text)
        val chess = CHESS.containsMatchIn(t)
        if (SPORTS.containsMatchIn(if (chess) t.replace(WORLD_CUP, " ") else t)) return "sports" // chess has a World Cup too
        if (GAMING.containsMatchIn(t) && !chess) return "gaming"
        return null
    }
}
