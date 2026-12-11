package com.nickbevers.iglomusic.secure

interface TokenStore {
    fun read(): String?
    fun write(token: String)
    fun remove()
}
