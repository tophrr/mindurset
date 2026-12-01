# Corpus notice

`worker/src/corpus/` is the retrieval corpus the Companion grounds its answers in. Source ids are
cited to the client, so the files, their headings and their licences travel together.

## Sources in corpus 2.0.0

| File | Content | Licence |
| --- | --- | --- |
| `action.md`, `all-or-nothing.md`, `rumination.md`, `safety-plan.md`, `self-compassion.md`, `sleep.md`, `stress.md` | The Mind-Ur-Set card library, written by this project | MIT (own work) |
| `thought-record.md` | Thought-record module, rewritten from Beck (1979) | Own work |
| `dwm.md` | *Doing What Matters in Times of Stress* (WHO 2020, ISBN 978-92-4-000391-0), English and Indonesian editions | CC BY-NC-SA 3.0 IGO |
| `pmplus.md` | *Problem Management Plus (PM+)*, WHO/MSD/MER/18.5 v1.1, English; the Indonesian text is an unofficial translation | CC BY-NC-SA 3.0 IGO |

## What the WHO licence requires

CC BY-NC-SA 3.0 IGO is **non-commercial**, requires **attribution**, and is **share-alike**:

- The app must name WHO as the source and show this notice before any release build ships with
  `dwm.md` or `pmplus.md`.
- The project may not sell the app or the service while these files are in the corpus.
- Derived corpora stay under the same licence; the markdown here is a derived, chunked form of the
  WHO text, and this notice carries forward.

The Indonesian PM+ text was translated outside WHO and must be labelled as an unofficial
translation; WHO has not reviewed it.

## Regenerating

`~/Hermes/mindurset-corpus-v2/ekspor_korpus.py` rebuilds `dwm.md`, `pmplus.md` and
`thought-record.md` from `~/Hermes/kec-ko-paper-uas/data/korpus.jsonl` and writes `manifest.json`
(paper chunk id → source id). The paper's own `mindurset-cards-v1` chunks are not copied: the card
files above already carry those topics at section level, with the ids the client has cited since
corpus 1.0.0.
