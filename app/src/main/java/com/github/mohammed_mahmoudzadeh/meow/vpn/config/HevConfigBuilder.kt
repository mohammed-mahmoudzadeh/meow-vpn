package com.github.mohammed_mahmoudzadeh.meow.vpn.config

object HevConfigBuilder {
    private const val SOCKS_PORT = 10808

    fun build(mtu: Int, tunIp: String): String {
        return """
            tunnel:
              name: tun0
              mtu: $mtu
              ipv4: $tunIp
              ipv6: 'fc00::1'
              icmp: 'reply'
              multi-queue: false
              offload: true
              post-up-script: null
              pre-down-script: null
            socks5:
              port: $SOCKS_PORT
              address: 127.0.0.1
              udp: 'udp'
              pipeline: false
            misc:
              task-stack-size: 24576
              max-session-count: 65535
              tcp-buffer-size: 4096
              connect-timeout: 10000
              read-write-timeout: 60000
              limit-nofile: 65535
              log-level: debug
              log-file: /data/user/0/com.github.mohammed_mahmoudzadeh.meow.vpn/files/hev.log
              pid-file: null
        """.trimIndent()
    }
}
