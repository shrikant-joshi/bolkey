# Language packs

Bolkey's add-on languages for the typing keys. The app downloads them from the public repository
shrikant-joshi/bolkey-packs, or the user adds a pack file by hand (Settings > Languages > Add a language pack).

| Pack | Kind | What it does |
|---|---|---|
| `hinglish-2.tsv.gz` | latin | Adds Hindi words in English letters (kya, hai, accha) to suggestions and autocorrect |
| `hi-phonetic-2.tsv.gz` | phonetic | Type Hindi in English letters, get Devanagari (namaste to नमस्ते) |
| `mr-phonetic-2.tsv.gz` | phonetic | The same for Marathi |
| `es` `fr` `de` `pt` `it` `id` `nl` `tr` `pl` `.tsv.gz` | latin | Spanish, French, German, Portuguese, Italian, Indonesian, Dutch, Turkish, Polish words for suggestions and autocorrect. Rows are `folded<TAB>written<TAB>weight`: folded is lower case without accents (see `fold()`, same as `Suggest.fold` in the app), written is the usual form when it differs (`esta<TAB>está`) |

Format: gzipped UTF-8 text. First line `#bolkey-pack 1<TAB>id<TAB>name<TAB>kind`, then `latin<TAB>native<TAB>weight` (0-255).

## Rebuild

Data (download on a machine with room, about 500 MB):
- AI4Bharat Aksharantar `hin.zip`, `mar.zip` from huggingface.co/datasets/ai4bharat/Aksharantar, unzipped to `aksharantar/hin`, `aksharantar/mar` (CC BY 4.0)
- Leipzig Corpora Collection word lists (`*-words.txt` only) under `leipzig/<corpus>/`. Hindi: `hin_news_2020_1M`, `hin_news_2022_1M`, `hin_news_2011_1M`,
  `hin_newscrawl_2012_1M`, `hin_newscrawl_2017_1M`, `hin_wikipedia_2021_1M`, `hin_mixed_2019_1M`, `hin-in_web_2015_1M`. Marathi: `mar_news_2020_300K`,
  `mar_news_2010_300K`, `mar_newscrawl_2016_300K`, `mar_wikipedia_2021_300K`, `mar-in_web_2015_300K`. To save disk, stream each one:
  `curl -sL https://downloads.wortschatz-leipzig.de/corpora/<corpus>.tar.gz | tar xz --wildcards '*-words.txt'`

Then `python3 build_packs.py <data dir> <out dir>`.

The other-language packs come from the Leipzig `<lang>_news_2023_300K` word lists (see `LATIN_LANGS`, only `*-words.txt` is needed, about 5 MB each):
`python3 build_packs.py latin <dir holding the corpus folders> <out dir>`. Words are ranked by corpus frequency; spellings are generated
from the Devanagari (romanize()) plus real spellings from Aksharantar that are close to a generated one.

Pack revisions: when a pack's data changes in a way older app versions may not handle (size, memory), it gets a new file name
(`hi-phonetic-2.tsv.gz`) and a higher `rev` in `LangPacks.CATALOG`. The old file stays in bolkey-packs for older app versions.
Rev 2 (0.7.12): 150,000 Hindi and Marathi words (was 60,000), 100,000 Hinglish spellings (was 50,000), noisy spellings filtered.
