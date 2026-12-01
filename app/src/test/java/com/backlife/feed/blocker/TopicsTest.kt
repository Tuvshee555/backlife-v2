package com.backlife.feed.blocker

import org.junit.Assert.assertEquals
import org.junit.Test

class TopicsTest {
    private fun manhwa(vararg a: String) = a.forEach { assertEquals(it, "manhwa", Topics.banned(it)) }
    private fun gaming(vararg a: String) = a.forEach { assertEquals(it, "gaming", Topics.banned(it)) }
    private fun fine(vararg a: String) = a.forEach { assertEquals(it, null, Topics.banned(it)) }

    @Test fun manhwaIsBanned() = manhwa(
        "Everyone at This Galactic Tournament Is a Monster | Manhwa Fresh", "From Frieren Manhwa", "Top 10 Manhuas",
        "He Was Reincarnated as an F-Rank Hunter", "SSS-Rank necromancer returns", "manhwa recap", "Anime Recap: full story",
        "Best webtoons of 2026", "Max Level Player Regressor", "isekai marathon", "one piece manga chapter 1100",
    )

    @Test fun gamingIsBannedExceptChess() {
        gaming(
            "CSGO highlights", "cs2 pro tips", "CS:GO funny moments", "Counter-Strike 2 major final", "s1mple faceit pov",
            "Minecraft but", "GTA 6 trailer breakdown", "Valorant gameplay", "Gaming setup tour", "Elden Ring walkthrough part 3",
            "let's play fortnite", "PS5 vs Xbox", "best mobile games 2026",
        )
        fine(
            "Chess gameplay: Magnus vs Hikaru", "GothamChess reviews my games", "How to win at chess", "Lichess speedrun to 2000",
            "chess gaming stream",
        )
    }

    @Test fun ordinaryVideosPass() = fine(
        "", "Linear regression explained", "Calculus 1 full course", "How to cook rice", "FIFA World Cup final highlights",
        "The Game Theory of everything", "Game of Thrones recap", "Database management lecture 4", "Managing your time",
        "Delta airlines review", "Costco haul", "frank ocean live", "a rank outsider wins the race", "csgodfather",
        "Let's play piano: beginner lesson", "Are aliens among us?", "Code walkthrough of my compiler", "House walkthrough tour",
        "Ronaldo's ranked goals", "Pakistan's rank in the table", "CS 2 lecture: data structures", "Guitar playthrough",
        "Warzone report from the front line",
    )
}
