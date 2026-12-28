# Copilot instructions

Read [`AGENTS.md`](../AGENTS.md) first and follow it.

- Purpose: clone the UID of the user's own MIFARE Classic access card from their Android wallet onto their own gen2 magic (CUID/FUID) cards, optionally in batch.
- Batch writing: `batch-cloner/` (no root). Wallet UID extraction: `vtool/` + temporary root, details in `docs/writeup.md`.
- Use placeholders such as `11223344`; never commit or echo real card UIDs, device serials or site names.
- Only claim results that were actually observed (build output, log lines, UID verification).
