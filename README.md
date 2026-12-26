# Files that Facet Files downloads

This branch holds no code. The app fetches these when a feature is switched on.

`siglip2.facet.00` to `.02`: the model of the smart photo search, in three parts (GitHub takes no file over 100 MB).
Joined: 245512347 bytes, SHA-256 `d4139d04f8c2ca5d520b254b0a7186de1cf9abe5ef2bba172d966318830ff161`.

Made from [SigLIP 2 B/16 224](https://huggingface.co/google/siglip2-base-patch16-224) by Google, Apache License 2.0 (`LICENSE`).
Changed from the original: weights stored in 8 bits, word list cut to what English and Persian need, own file format
(`gallery/tools/sense_model.py` on `main`).
