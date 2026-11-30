# Genres and posters from TMDB

With a free TMDB key, Reelhouse:

- sorts the Movies and Series tabs into genre rows (Action, Comedy, Drama, …)
- uses TMDB's posters and backdrops instead of your provider's, which are often missing, blurry or wrong
- fills in ratings your provider leaves blank

Without a key, everything works as before, with rows taken from your provider's categories.

## Get a key (about 2 minutes)

1. Create a free account at <https://www.themoviedb.org/signup>.
2. Go to **Settings → API** (<https://www.themoviedb.org/settings/api>) and request a key. Choose **Developer** and describe it as a personal app.
3. Copy either the **API Key** (a short string of letters and numbers) or the **API Read Access Token** (a long one starting with `eyJ`). Either works.

## Add it to the build

In this repository on GitHub, go to **Settings → Secrets and variables → Actions → Variables** and add:

| Name           | Value       |
|----------------|-------------|
| `TMDB_API_KEY` | your key    |

The next build has it built in, so there's nothing to type on the TV.

## How matching works

- If your provider includes a TMDB ID for a title, that's used directly.
- Otherwise the app searches TMDB by the title (without tags like "4K" or "EN -") and year, and only accepts a result whose name matches and whose year is within one year. Anything uncertain stays in an **Other** row rather than getting the wrong genre or poster.
- Results are saved on the device. The first run looks up about 30 titles a second in the background, starting with My List, Continue Watching and the newest additions. Rows refresh as results arrive, and after that only new titles are looked up. Titles that weren't found are retried after two weeks.
- **Settings → Movies & Series rows** switches between genre rows and your provider's categories, and shows how many titles matched.

This product uses the TMDB API but is not endorsed or certified by TMDB.
