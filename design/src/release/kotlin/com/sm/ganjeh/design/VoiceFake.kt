package com.sm.ganjeh.design

/** Only test builds have a fake recogniser. */
internal val voiceFake: ((Heard) -> Ears)? get() = null
