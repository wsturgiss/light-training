package com.wsturgiss.training

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Runs [block] with a 127.0.0.1 port that refuses connections. The port is held by a bound,
 * non-listening [Socket] for the whole block, so no other socket in the test JVM can take it
 * and a client can't be handed it as its own source port. Connecting to it gets a reset
 * every time.
 */
inline fun <T> withRefusingPort(block: (port: Int) -> T): T =
    Socket().use { holder ->
        holder.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        block(holder.localPort)
    }
