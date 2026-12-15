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
    private val SPORTS = Regex("\\b(football|footballers?|soccer|futbol|premier league|champions league|europa league|la liga|serie a|bundesliga|ligue 1|uefa|fifa|world cup|euro 20[0-9][0-9]|copa america|ballon d'?or|el clasico|match highlights|all goals|goals and highlights|transfer news|messi|ronaldo|cristiano|neymar|mbappe|haaland|bellingham|vinicius|lamine yamal|mo salah|de bruyne|harry kane|lewandowski|modric|benzema|zidane|maradona|guardiola|mourinho|klopp|ancelotti|real madrid|fc barcelona|barca|manchester united|man united|man utd|manchester city|man city|liverpool fc|arsenal fc|chelsea fc|tottenham|bayern|psg|juventus|inter milan|ac milan|atletico madrid|dortmund|nfl|super bowl|touchdowns?|quarterbacks?|basketball|nba|wnba|euroleague|fiba|march madness|slam dunk|dunks?|lebron|steph(en)? curry|kobe bryant|michael jordan|giannis|jokic|doncic|kevin durant|wembanyama|lakers|celtics|knicks|golden state warriors|chicago bulls)\\b")
    private val CHESS = Regex("\\b(chess|lichess|gothamchess|chessbrah|checkmate|grandmasters?|carlsen|hikaru|levy rozman|gukesh|praggnanandhaa|pragg|nepomniachtchi|firouzja|caruana|kasparov|bobby fischer|stockfish|sicilian defen[cs]e|queen'?s gambit|king'?s indian|caro[- ]kann|london system|en passant|agadmator|naroditsky|anna cramling|botez|eric rosen)\\b")
    private val GAMING = Regex("\\b(gameplay|gaming|gamers?|esports|e-sports|speedruns?|streamers?|twitch (clips?|streams?|streamers?)|video games?|pc games?|mobile games?|battle royale|playstation|ps[45]|xbox|nintendo|cs ?go|cs:go|cs2|cs 1\\.6|counter[- ]?strike|standoff 2|faceit|hltv|esea|matchmaking|awp|awper|wallbang|no[- ]?scope|frag ?movie|crosshair|global elite|lineups|eco round|pistol round|1v[2-5]|s1mple|zywoo|m0nesy|monesy|ropz|dev1ce|b1t|aleksib|karrigan|twistzz|elige|stewie2k|coldzera|kennys|olofmeister|sh1ro|ax1le|xantares|woxic|hooxi|dupreeh|xyp9x|gla1ve|mezii|flamez|spinx|torzsi|xertion|siuhy|jimpphat|brollan|w0nderful|zont1x|magixx|donk|techno4k|senzu|mzinho|natus vincere|navi|faze clan|g2 esports|team vitality|astralis|mousesports|mouz|team spirit|virtus\\.?pro|team liquid|fnatic|ninjas in pyjamas|eternal fire|mongolz|cloud9|furia esports|esl pro league|esl one|iem (katowice|cologne|rio|dallas|chengdu|sydney)|intel extreme masters|blast premier|pgl|valorant|vct|tenz|aspas|demon1|derke|zekken|f0rsaken|sinatraa|kyedae|shahzam|paper rex|100 thieves|evil geniuses|karmine corp|team heretics|fortnite|minecraft|roblox|gta|pubg|free fire|mobile legends|mlbb|dota|league of legends|lol esports|wild rift|honor of kings|call of duty|warzone 2|cod mobile|codm|apex legends|overwatch|rainbow six|rocket league|genshin|honkai|wuthering waves|zenless|elden ring|dark souls|sekiro|bloodborne|god of war|the last of us|red dead|rdr2|cyberpunk 2077|witcher 3|skyrim|zelda|pokemon|tekken|street fighter|mortal kombat|smash bros|world of warcraft|hearthstone|diablo|starcraft|age of empires|cities skylines|sims 4|tarkov|dayz|battlefield|destiny 2|path of exile|baldur'?s gate|hogwarts legacy|palworld|lethal company|helldivers|marvel rivals|deadlock|terraria|stardew|hollow knight|fall guys|ea fc|ea sports fc|fc 2[4-9]|fifa 2[0-9]|ultimate team|efootball|nba 2k[0-9]*|clash royale|clash of clans|brawl stars)\\b")
    // <<< lists

    /** Is this about chess? Chess is allowed, and excuses a video from the gaming list. */
    fun isChess(text: String): Boolean = CHESS.containsMatchIn(text.lowercase())

    /** "sports", "gaming" or null. */
    fun banned(text: String): String? {
        val t = text.lowercase()
        if (SPORTS.containsMatchIn(t)) return "sports"
        if (GAMING.containsMatchIn(t) && !CHESS.containsMatchIn(t)) return "gaming"
        return null
    }
}
