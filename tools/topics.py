#!/usr/bin/env python3
"""The banned YouTube topics, in one place.

The same word lists are needed in three languages: Kotlin (the phone app), JavaScript (the
browser extension) and PowerShell (the computer's watcher). Edit the lists here, then run

    python3 tools/topics.py

which rewrites the marked sections of those three files and re-embeds the extension into
tools/pc/BackLifePC.cmd. Entries are lower-case regular-expression fragments that mean the
same in Java, JavaScript and .NET; they are matched as whole words, in a text whose accents
and curly quotes were taken off ("Doncic", "ballon d'or").

What gets a video closed, in this order:
  sports  any SPORTS word: football (both kinds) and basketball
  gaming  any GAMING word, unless a CHESS word is there too

Chess is allowed: its words do not close anything, they only excuse a video from the gaming
list, where YouTube and its titles often file it ("chess gameplay", category "Gaming").
(Chess was banned for a while, and manhwa before that; the owner took both off again.)
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

CHESS = [
    "chess", "lichess", "gothamchess", "chessbrah", "carlsen", "hikaru", "levy rozman",
    "gukesh", "praggnanandhaa", "pragg", "nepomniachtchi", "firouzja", "caruana", "kasparov", "bobby fischer",
    "stockfish", "sicilian defen[cs]e", "queen'?s gambit", "king'?s indian", "caro[- ]kann", "london system",
    "en passant", "agadmator", "naroditsky", "anna cramling", "botez", "eric rosen",
]

# Football, the round ball and the American kind, and basketball. Ordinary words that are
# also a club or a player ("arsenal", "chelsea", "barcelona", "curry", "bulls") are left
# out or tied to another word, so a city guide or a recipe is not closed. "(?! ...)" and
# "(?<! ...)" let one innocent phrase past a word and keep the word: "(?<!nike )dunks?".
SPORTS = [
    "football", "footballers?", "soccer", "futbol", "premier league", "champions league", "europa league", "la ?liga",
    "serie a", "bundesliga", "ligue 1", "uefa", "fifa", "world cup", "euro 20[0-9][0-9]", "copa america",
    "ballon d'?or", "el clasico", "match highlights", "full game highlights", "all goals(?! (you|i|we|for|in life))", "goals and highlights", "transfer news",
    "messi", "ronaldo", "cristiano", "neymar", "mbappe", "haaland", "bellingham(?!,? (washington|wa))", "vinicius(?! de moraes)", "lamine yamal",
    "mo salah", "de bruyne", "harry kane", "lewandowski", "modric", "benzema", "zidane", "maradona", "guardiola",
    "mourinho", "klopp", "ancelotti",
    "real madrid", "fc barcelona", "barca", "manchester united", "man united", "man utd", "manchester city",
    "man city", "liverpool fc", "arsenal fc", "chelsea fc", "tottenham", "bayern(?! reise)", "psg", "juventus",
    "inter milan", "ac milan", "atletico madrid", "dortmund(?! christmas)",
    "nfl", "super bowl", "(?<!starship )(?<!rover )touchdowns?(?! on (mars|the moon))", "quarterbacks?",
    "basketball", "nba", "wnba", "euroleague", "fiba", "march madness", "slam dunk", "(?<!nike )(?<!sb )dunks?(?! (low|high|cleaning))",
    "lebron", "steph(en)? curry", "kobe bryant", "michael jordan", "giannis", "jokic", "doncic", "kevin durant", "wembanyama",
    "lakers", "celtics", "knicks", "golden state warriors", "chicago bulls",
]

GAMING = [
    # the word itself
    "gameplay", "gaming", "gamers?", "esports", "e-sports", "speedruns?", "(?<!paper )streamers?(?! api)", "twitch (clips?|streams?|streamers?)",
    "video games?", "pc games?", "mobile games?", "battle royale", "playstation", "ps[45]( ?pro)?", "xbox", "nintendo",
    # Counter-Strike
    "cs ?go", "cs:go", "cs2(?! (lecture|exam|homework|midterm))", r"cs 1\.6", "counter[- ]?strike", "standoff 2", "faceit", "hltv", "esea",
    "(?<!stable )(?<!indian )matchmaking(?! algorithm)",
    "awp", "awper", "wallbang", "no[- ]?scope", "frag ?movie", "crosshair(?! cursor)", "global elite", "(?<!coachella )(?<!festival )lineups", "eco round",
    "pistol round", "1v[2-5]",
    "s1mple", "zywoo", "m0nesy", "monesy", "ropz", "dev1ce", "b1t", "aleksib", "karrigan", "twistzz",
    "elige(?! (bien|tu|un|una|el|la|lo|que))",
    "stewie2k", "coldzera", "kennys", "olofmeister", "sh1ro", "ax1le", "xantares", "woxic", "hooxi", "dupreeh",
    "xyp9x", "gla1ve", "mezii", "flamez", "spinx", "torzsi", "xertion", "siuhy", "jimpphat", "brollan", "w0nderful",
    "zont1x", "magixx", "donk", "techno4k", "senzu", "mzinho",
    "natus vincere", "navi(?! mumbai)", "faze clan", "g2 esports", "team vitality", "astralis", "mousesports", "mouz",
    "(?<!build )(?<!building )(?<!the )team spirit(?! (at|in|building|activities|activity|games))", r"virtus\.?pro", "team liquid", "fnatic", "ninjas in pyjamas", "eternal fire", "mongolz",
    "(?<!aws )cloud9(?! (ide|tutorial))", "furia esports",
    "esl pro league", "esl one", "iem (katowice|cologne|rio|dallas|chengdu|sydney)", "intel extreme masters",
    "blast premier", "pgl",
    # Valorant
    "valorant", "vct", "tenz", "aspas", "demon1", "derke", "zekken", "f0rsaken", "sinatraa", "kyedae", "shahzam",
    "paper rex", "100 thieves", "evil geniuses", "karmine corp", "team heretics",
    # other games
    "fortnite", "minecraft", "roblox", "gta ?([3-6]|v|vi|iv)", "gta(?! (housing|real estate|condo))", "pubg",
    "(?<!smoke[- ])free fire(?! pit)", "mobile legends", "mlbb", "dota ?2?", "league of legends",
    "lol esports", "wild rift", "honor of kings", "call of duty", "warzone 2", "cod mobile", "codm", "apex legends",
    "overwatch", "rainbow six", "rocket league", "genshin", "honkai", "wuthering waves", "zenless", "elden ring",
    "dark souls", "sekiro", "bloodborne", "god of war", "the last of us", "red dead", "rdr2", "cyberpunk 2077",
    "witcher 3", "skyrim", "zelda(?! fitzgerald)", "pokemon", "tekken", "street fighter", "mortal kombat", "smash bros",
    "world of warcraft", "hearthstone", "(?<!lamborghini )diablo", "starcraft", "age of empires", "cities skylines", "sims 4",
    "tarkov", "dayz", "battlefield(?! (medicine|tactics|surgery|surgeon|history|tour))", "destiny 2", "path of exile", "baldur'?s gate", "hogwarts legacy", "palworld",
    "lethal company", "helldivers", "marvel rivals", "deadlock(?! (in|and|or|prevention|avoidance|detection|problem|handling|recovery))", "terraria", "stardew", "hollow knight", "silksong", "black myth", "fall guys",
    "ea ?fc", "ea sports fc", "fc ?2[4-9]", "fifa ?2[0-9]", "ultimate team", "efootball", "nba ?2k ?[0-9]*",
    "clash royale", "clash of clans", "brawl stars",
]


def group(words):
    return r"\b(" + "|".join(words) + r")\b"


# Mongolian, as \uXXXX: football, basketball (with or without the space), Messi, Ronaldo;
# e-sport, PUBG, video game. Outside the whole-word group, since JavaScript's \b knows only
# Latin letters; that also lets the words' endings follow them.
SPORTS_MN = r"\u0445\u04e9\u043b ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u0441\u0430\u0433\u0441\u0430\u043d ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u043c\u0435\u0441\u0441\u0438|\u0440\u043e\u043d\u0430\u043b\u0434\u043e"
GAMING_MN = r"\u043a\u0438\u0431\u0435\u0440 ?\u0441\u043f\u043e\u0440\u0442|\u043f\u0430\u0431\u0433|\u0432\u0438\u0434\u0435\u043e \u0442\u043e\u0433\u043b\u043e\u043e\u043c"

RX = {"sports": group(SPORTS) + "|" + SPORTS_MN, "chess": group(CHESS), "gaming": group(GAMING) + "|" + GAMING_MN}

for name, rx in RX.items():
    re.compile(rx)  # a typo in a fragment should fail here, not on the phone
    if any(ord(c) > 127 for c in rx):
        sys.exit(f"{name}: keep the fragments plain ASCII (write other characters as \\uXXXX)")


def replace_between(path, start, end, body):
    full = os.path.join(ROOT, path)
    s = open(full, newline="").read()
    crlf = "\r\n" in s
    s = s.replace("\r\n", "\n")
    if start not in s or end not in s:
        sys.exit(f"{path}: marker lines not found")
    i = s.index(start) + len(start)
    j = s.index(end)
    s = s[:i] + "\n" + body.rstrip("\n") + "\n" + s[j:]
    open(full, "w", newline="").write(s.replace("\n", "\r\n") if crlf else s)
    print("updated", path)


def kotlin(rx):
    return '"' + rx.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def js(rx):
    return "/" + rx.replace("/", "\\/") + "/"


def ps(rx):
    return "'" + rx.replace("'", "''") + "'"


replace_between("app/src/main/java/com/backlife/feed/blocker/Topics.kt", "    // >>> lists (written by tools/topics.py; do not edit here)", "    // <<< lists", "\n".join([
    f"    internal val SPORTS = Regex({kotlin(RX['sports'])})",
    f"    internal val CHESS = Regex({kotlin(RX['chess'])})",
    f"    internal val GAMING = Regex({kotlin(RX['gaming'])})",
]))
replace_between("tools/pc/ext/common.js", "  // >>> lists (written by tools/topics.py; do not edit here)", "  // <<< lists", "\n".join([
    f"  var SPORTS = {js(RX['sports'])};",
    f"  var CHESS = {js(RX['chess'])};",
    f"  var GAMING = {js(RX['gaming'])};",
]))
replace_between("tools/pc/BackLifePC.cmd", "# >>> lists (written by tools/topics.py; do not edit here)", "# <<< lists", "\n".join([
    f"$Sports = {ps(RX['sports'])}",
    f"$Chess = {ps(RX['chess'])}",
    f"$Gaming = {ps(RX['gaming'])}",
]))
subprocess.check_call([sys.executable, os.path.join(ROOT, "tools/pc/embed.py")])
