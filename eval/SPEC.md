# Category spec (frozen before any rules were written)

Every saved link gets exactly one category.

| Category | Meaning | Examples |
|---|---|---|
| `jobs` | A job posting, hiring post, careers page, internship, "we're hiring" | LinkedIn /jobs/view, Naukri, Greenhouse, Lever, "We're hiring a backend engineer" tweet |
| `people` | A link to a *person or account itself*, not one of their posts | LinkedIn /in/ profile, X profile root, Instagram profile root, GitHub user page |
| `learning` | Teaches something: tutorial, course, guide, docs, explainer, roadmap, interview prep, "how to" thread | freeCodeCamp article, YouTube tutorial, Coursera course, "10 SQL tips" thread |
| `tech` | Technology that is not primarily teaching: product launches, AI news, repos, gadgets, dev tools, startups | GitHub repo, "OpenAI releases ...", phone review, Hacker News post |
| `news` | Current events that are not tech: politics, world, business/markets, sport results, local news | Reuters article, "Sensex falls 800 points" |
| `entertainment` | Memes, funny reels, music, movies/series, celebrities, sports highlights, travel/food reels | Instagram meme reel, movie trailer, song |
| `shopping` | A product page, deal, store or price | Amazon/Flipkart product, "50% off" deal post |
| `unsure` | Not enough information to tell, or fits none of the above | Fetch failed on a bare x.com post link, personal photo post |

## Tie-break order
When a link fits more than one category, pick the first in this list:
`jobs` > `people` > `shopping` > `learning` > `tech` > `news` > `entertainment`

So a tutorial about a new AI tool is `learning`, and a news story about a tech layoff is `tech`.

## Rules for `unsure`
- A wrong confident label is worse than `unsure`.
- If the fetch failed and the URL alone does not decide the category, the answer is `unsure`.
