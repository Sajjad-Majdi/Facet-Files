# Files that Facet Files downloads

This branch holds no code. The app fetches these when a feature is switched on.

`gemma.facet.00` and `.01`: the model of the smart photo search, in two parts (GitHub takes no file over 100 MB).
Joined: 176654848 bytes, SHA-256 `58b66ee0e75e73c2b3ba56d774d4b82cffc8b74e500a6a9c356b5b3b738098ea`.

Made from [EmbeddingGemma 2](https://huggingface.co/google/embeddinggemma-2) by Google, Apache License 2.0 (`LICENSE`).
Changed from the original: only the picture and word sides, weights stored in 4 bits (a few small ones in 8), word
list cut to what English and Persian need, own file format (`gallery/tools/sense_model.py` on `main`).
