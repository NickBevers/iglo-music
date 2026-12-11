package com.nickbevers.iglomusic.secure

class FakeTokenStore(initialToken: String? = null) : TokenStore {
    @Volatile
    private var token: String? = initialToken

    override fun read(): String? = token

    override fun write(token: String) {
        this.token = token
    }

    override fun remove() {
        token = null
    }
}
