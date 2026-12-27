package com.github.mohammed_mahmoudzadeh.meow.vpn.config

object HevConfigBuilder {
    private const val SOCKS_PORT = XrayConfigBuilder.SOCKS_PORT

    fun build(mtu: Int, tunIp: String, logFilePath: String): String {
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
              username: '${LocalProxyAuth.username}'
              password: '${LocalProxyAuth.password}'
              pipeline: false
            misc:
              task-stack-size: 24576
              max-session-count: 65535
              tcp-buffer-size: 4096
              connect-timeout: 10000
              read-write-timeout: 60000
              limit-nofile: 65535
              log-level: warn
              log-file: '$logFilePath'
              pid-file: null
        """.trimIndent()
    }
}
