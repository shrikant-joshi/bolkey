# Language packs

Bolkey's add-on languages for the typing keys. The app downloads them from the public repository
shrikant-joshi/bolkey-packs, or the user adds a pack file by hand (Settings > Languages > Add a language pack).

| Pack | Kind | What it does |
|---|---|---|
| `hinglish.tsv.gz` | latin | Adds Hindi words in English letters (kya, hai, accha) to suggestions and autocorrect |
| `hi-phonetic.tsv.gz` | phonetic | Type Hindi in English letters, get Devanagari (namaste to नमस्ते) |
| `mr-phonetic.tsv.gz` | phonetic | The same for Marathi |
| `es` `fr` `de` `pt` `it` `id` `nl` `tr` `pl` `.tsv.gz` | latin | Spanish, French, German, Portuguese, Italian, Indonesian, Dutch, Turkish, Polish words for suggestions and autocorrect. Rows are `folded<TAB>written<TAB>weight`: folded is lower case without accents (see `fold()`, same as `Suggest.fold` in the app), written is the usual form when it differs (`esta<TAB>está`) |

Format: gzipped UTF-8 text. First line `#bolkey-pack 1<TAB>id<TAB>name<TAB>kind`, then `latin<TAB>native<TAB>weight` (0-255).

## Rebuild

Data (download on a machine with room, about 500 MB):
- AI4Bharat Aksharantar `hin.zip`, `mar.zip` from huggingface.co/datasets/ai4bharat/Aksharantar, unzipped to `aksharantar/hin`, `aksharantar/mar` (CC BY 4.0)
- Leipzig Corpora Collection word lists: `hin_news_2020_1M`, `mar_news_2020_100K`, `mar_wikipedia_2021_300K` (`*-words.txt`) under `leipzig/`

Then `python3 build_packs.py <data dir> <out dir>`.

The other-language packs come from the Leipzig `<lang>_news_2023_300K` word lists (see `LATIN_LANGS`, only `*-words.txt` is needed, about 5 MB each):
`python3 build_packs.py latin <dir holding the corpus folders> <out dir>`. Words are ranked by corpus frequency; spellings are generated
from the Devanagari (romanize()) plus real spellings from Aksharantar that are close to a generated one.
