package com.nickbevers.iglomusic.secure

interface TokenStore {
    fun read(): String?

    /** Whether a token is saved, without reading it where that is costly. */
    fun has(): Boolean = !read().isNullOrEmpty()
    fun write(token: String)
    fun remove()
}
