package linksorter.core

import linksorter.core.Category.ENTERTAINMENT
import linksorter.core.Category.JOBS
import linksorter.core.Category.LEARNING
import linksorter.core.Category.NEWS
import linksorter.core.Category.PEOPLE
import linksorter.core.Category.SHOPPING
import linksorter.core.Category.TECH

/** All classification rules, kept as plain data so the eval harness can audit them (gate G5). */
object Rules {
    private fun r(c: Category, host: String, path: String? = null) =
        UrlRule(c, host, path?.let { Regex(it, RegexOption.IGNORE_CASE) } ?: UrlRule.ANY)

    private const val X_RESERVED = "home|explore|search|notifications|messages|i|settings|hashtag|compose|intent|share|login"
    private const val IG_RESERVED = "p|reel|reels|stories|explore|tv|accounts|direct|about|legal"
    private const val FB_RESERVED = "share|watch|reel|reels|groups|events|marketplace|photo|photo\\.php|video\\.php|story\\.php|permalink\\.php|sharer\\.php|login|login\\.php|gaming|stories|hashtag|help"
    private const val GH_RESERVED = "orgs|topics|features|marketplace|explore|settings|login|about|pricing|sponsors|collections|trending|search|notifications|pulls|issues|apps"

    /** Certain: the URL alone decides. First match wins. */
    val url: List<UrlRule> = listOf(
        // personal docs and drives: private files, nothing to sort by
        r(Category.UNSURE, "docs.google.com"), r(Category.UNSURE, "drive.google.com"),
        // jobs
        r(JOBS, "linkedin.com", "/jobs(/.*)?|/company/[^/]+/jobs(/.*)?"),
        r(JOBS, "naukri.com", "/job-listings.*"),
        r(JOBS, "greenhouse.io"), r(JOBS, "lever.co"), r(JOBS, "ashbyhq.com"), r(JOBS, "myworkdayjobs.com"),
        r(JOBS, "wellfound.com", "/jobs.*"), r(JOBS, "angel.co", "/jobs.*"),
        r(JOBS, "indeed.com", "/(viewjob|jobs|rc/clk|m/viewjob).*"),
        r(JOBS, "glassdoor.co.in", "/job-listing.*"), r(JOBS, "glassdoor.com", "/job-listing.*"),
        r(JOBS, "instahyre.com", "/job.*"), r(JOBS, "internshala.com", "/(internship|job)s?/.*"),
        r(JOBS, "unstop.com", "/(jobs|internships)/.*"), r(JOBS, "foundit.in", "/job.*"),
        r(JOBS, "careers."), r(JOBS, "jobs."), r(JOBS, "*", "/(careers?|jobs)(/.*)?"),
        // people: a profile root, not one of its posts
        r(PEOPLE, "linkedin.com", "/in/[^/]+/?"),
        r(PEOPLE, "x.com", "/(?!($X_RESERVED)/?$)[A-Za-z0-9_]{1,15}/?"),
        r(PEOPLE, "twitter.com", "/(?!($X_RESERVED)/?$)[A-Za-z0-9_]{1,15}/?"),
        r(PEOPLE, "instagram.com", "/(?!($IG_RESERVED)/?$)[A-Za-z0-9._]{1,30}/?"),
        r(PEOPLE, "github.com", "/(?!($GH_RESERVED)/?$)[A-Za-z0-9-]{1,39}/?"),
        r(PEOPLE, "youtube.com", "/(@[^/]+|c/[^/]+|channel/[^/]+|user/[^/]+)/?"),
        r(PEOPLE, "medium.com", "/@[^/]+/?"),
        r(PEOPLE, "facebook.com", "/(?!($FB_RESERVED)/?$)[A-Za-z0-9.]{1,50}/?|/profile\\.php"),
        // shopping
        r(SHOPPING, "amazon.in", "(/.*)?/(dp|gp/product|gp/aw/d)/.*"),
        r(SHOPPING, "amazon.com", "(/.*)?/(dp|gp/product|gp/aw/d)/.*"),
        r(SHOPPING, "amzn.to"), r(SHOPPING, "amzn.in"), r(SHOPPING, "a.co"),
        r(SHOPPING, "flipkart.com", "/.*/p/.*"), r(SHOPPING, "dl.flipkart.com"), r(SHOPPING, "fkrt.it"),
        r(SHOPPING, "myntra.com"), r(SHOPPING, "ajio.com"), r(SHOPPING, "nykaa.com"), r(SHOPPING, "meesho.com"),
        r(SHOPPING, "croma.com"), r(SHOPPING, "tatacliq.com"), r(SHOPPING, "snapdeal.com"), r(SHOPPING, "reliancedigital.in"),
        // learning sites
        r(LEARNING, "coursera.org"), r(LEARNING, "udemy.com", "/course/.*"), r(LEARNING, "freecodecamp.org"),
        r(LEARNING, "geeksforgeeks.org"), r(LEARNING, "roadmap.sh"), r(LEARNING, "w3schools.com"),
        r(LEARNING, "khanacademy.org"), r(LEARNING, "edx.org"), r(LEARNING, "nptel.ac.in"), r(LEARNING, "leetcode.com"),
        r(LEARNING, "hackerrank.com"), r(LEARNING, "neetcode.io"), r(LEARNING, "takeuforward.org"),
        r(LEARNING, "developer.android.com"), r(LEARNING, "developer.mozilla.org"), r(LEARNING, "docs."),
        r(LEARNING, "readthedocs.io"), r(LEARNING, "kaggle.com", "/learn.*"), r(LEARNING, "codecademy.com"),
        r(LEARNING, "programiz.com"), r(LEARNING, "tutorialspoint.com"), r(LEARNING, "javatpoint.com"),
        r(LEARNING, "baeldung.com"), r(LEARNING, "realpython.com"),
        // entertainment-only services
        r(ENTERTAINMENT, "open.spotify.com"), r(ENTERTAINMENT, "music.youtube.com"), r(ENTERTAINMENT, "netflix.com"),
        r(ENTERTAINMENT, "primevideo.com"), r(ENTERTAINMENT, "hotstar.com"), r(ENTERTAINMENT, "imdb.com"),
        r(ENTERTAINMENT, "jiosaavn.com"), r(ENTERTAINMENT, "gaana.com"), r(ENTERTAINMENT, "music.apple.com"),
    )

    /** Whether the address alone makes a link a job or a profile. */
    fun certain(host: String, path: String): Category? = url.firstOrNull { it.matches(host, path) }?.category

    /** Titles that only profile pages have, e.g. "Name (@handle) • Instagram photos and videos". */
    val profileTitles: List<Regex> = listOf(
        Regex("""\(@[\w.]+\) • Instagram photos and videos"""),
        Regex("""\(@\w+\) / (X|Twitter)$"""),
        Regex("""^[^|]+ - [^|]+ \| LinkedIn$"""),
    )

    /** One extra vote for the site a link is on. First match only, so put specific rules first. */
    val siteHints: List<UrlRule> = listOf(
        r(TECH, "*", ".*/(tech|technology|gadgets|ai)(/.*)?"), // not (/[^/]+)*: that recurses per segment and overflows the stack
        r(TECH, "gadgets.ndtv.com"), r(TECH, "gadgets360.com"),
        r(TECH, "techcrunch.com"), r(TECH, "theverge.com"), r(TECH, "arstechnica.com"), r(TECH, "wired.com"),
        r(TECH, "engadget.com"), r(TECH, "inc42.com"), r(TECH, "yourstory.com"), r(TECH, "9to5google.com"),
        r(TECH, "9to5mac.com"), r(TECH, "androidauthority.com"), r(TECH, "xda-developers.com"), r(TECH, "gsmarena.com"),
        r(TECH, "news.ycombinator.com"), r(TECH, "producthunt.com"), r(TECH, "huggingface.co"),
        r(TECH, "github.com", "/[^/]+/[^/]+(/.*)?"), r(TECH, "techradar.com"), r(TECH, "venturebeat.com"),
        r(NEWS, "reuters.com"), r(NEWS, "bbc.com"), r(NEWS, "bbc.co.uk"), r(NEWS, "thehindu.com"), r(NEWS, "ndtv.com"),
        r(NEWS, "indianexpress.com"), r(NEWS, "hindustantimes.com"), r(NEWS, "timesofindia.indiatimes.com"),
        r(NEWS, "indiatoday.in"), r(NEWS, "cnn.com"), r(NEWS, "nytimes.com"), r(NEWS, "theguardian.com"),
        r(NEWS, "aljazeera.com"), r(NEWS, "apnews.com"), r(NEWS, "livemint.com"), r(NEWS, "economictimes.indiatimes.com"),
        r(NEWS, "moneycontrol.com"), r(NEWS, "business-standard.com"), r(NEWS, "news18.com"), r(NEWS, "thewire.in"),
        r(NEWS, "scroll.in"), r(NEWS, "theprint.in"), r(NEWS, "espncricinfo.com"), r(NEWS, "cricbuzz.com"),
        r(NEWS, "firstpost.com"), r(NEWS, "deccanherald.com"), r(NEWS, "news.google.com"),
    )

    /**
     * Words saying what *kind* of post this is. Any hit decides the category (SPEC tie-break order),
     * so a tutorial about Python is learning and a meme about coders is entertainment.
     */
    val types: Map<Category, List<String>> = mapOf(
        JOBS to listOf(
            "hiring", "we're hiring", "we are hiring", "is hiring", "job opening", "job openings", "openings",
            "vacancy", "vacancies", "apply now", "apply here", "apply before", "job application", "off campus",
            "off-campus", "campus drive", "hiring drive", "internship", "walk-in", "recruitment", "job alert",
            "send resume", "open role", "open roles", "open positions", "join our team", "stipend",
        ),
        SHOPPING to listOf(
            "loot", "discount", "% off", "coupon", "bank offer", "flash sale", "price drop",
            "black friday", "big billion", "great indian", "cashback", "lowest price", "add to cart", "best price",
            "free delivery",
        ),
        LEARNING to listOf(
            "tutorial", "tutorials", "course", "courses", "guide", "how to", "roadmap", "cheat sheet", "cheatsheet",
            "tips", "interview questions", "interview prep", "explained", "step by step", "for beginners", "lecture",
            "crash course", "masterclass", "playlist", "handbook", "deep dive", "documentation", "you should know",
            "save this", "bookmark",
        ),
        TECH to listOf("launches", "launched", "released", "ships", "shipped", "funding", "raises", "beta", "open-sourced"),
        NEWS to listOf("breaking", "live updates", "match report", "verdict"),
        ENTERTAINMENT to listOf(
            "meme", "memes", "funny", "lol", "😂", "🤣", "trailer", "official video", "music video", "comedy", "vlog",
            "prank", "standup", "stand-up", "🍿", "relatable", "lyrics", "highlights",
        ),
    )

    /** Subject words. They only vote when no type word matched. */
    val topics: Map<Category, List<String>> = mapOf(
        JOBS to listOf("interns", "referral", "freshers", "ctc", "lpa", "job", "jobs", "careers", "your resume"),
        SHOPPING to listOf("price", "buy", "mrp", "emi", "deal", "deals", "sale"),
        LEARNING to listOf(
            "learn", "learning", "beginners", "notes", "practice", "resources", "dsa", "leetcode", "system design",
            "awesome", "101", "fundamentals", "in depth", "lessons", "mistakes", "commands", "concepts", "cracked",
            "preparation", "study",
        ),
        TECH to listOf(
            "ai", "a.i.", "openai", "chatgpt", "gpt", "llm", "llms", "gemini", "claude", "anthropic", "model",
            "models", "startup", "startups", "release", "app", "software", "developer", "developers", "code", "coding",
            "programming", "smartphone", "phone", "laptop", "chip", "gadget", "foldable", "iphone", "android", "pixel",
            "google", "apple", "microsoft", "nvidia", "samsung", "layoff", "layoffs", "saas", "api", "open source",
            "github", "rust", "python", "javascript", "typescript", "react", "next.js", "kotlin", "cloud", "aws",
            "cybersecurity", "data breach", "robot", "robotics", "tech", "it services", "editor", "framework",
            "database", "agents", "building in public", "product hunt", "feature", "update", "review",
        ),
        NEWS to listOf(
            "election", "elections", "government", "minister", "pm modi", "parliament", "lok sabha", "court",
            "supreme court", "high court", "police", "sensex", "nifty", "rbi", "repo rate", "inflation", "gdp",
            "budget", "war", "ceasefire", "killed", "dead", "fire", "accident", "rain", "flood", "floods",
            "weather", "aqi", "air quality", "protest", "wickets", "beat", "wins", "won", "series", "policy",
            "tariff", "stock market", "markets", "shares", "senate", "president", "chief minister", "cm", "state",
            "city", "schools", "storm", "earthquake", "auction", "bill", "strike",
        ),
        ENTERTAINMENT to listOf(
            "movie", "movies", "film", "song", "songs", "music", "album", "web series", "travel", "trip", "food",
            "recipe", "foodie", "celebrity", "bollywood", "dance", "challenge", "mood", "vibes", "when you",
            "concert", "anime", "gaming", "gameplay",
        ),
    )

    /** Every keyword, for the hygiene audit (gate G5). */
    val keywords: Map<Category, List<String>> get() = Category.entries.associateWith { types[it].orEmpty() + topics[it].orEmpty() }
}
