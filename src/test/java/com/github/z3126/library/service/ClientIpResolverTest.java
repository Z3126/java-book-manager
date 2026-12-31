package com.github.z3126.library.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientIpResolverTest {

    private static MockHttpServletRequest request(String peer, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    @Test
    void forwardedHeaderIsIgnoredWhenNoProxyIsTrusted() {
        ClientIpResolver resolver = new ClientIpResolver("");
        assertThat(resolver.resolve(request("10.0.0.1", "203.0.113.9"))).isEqualTo("10.0.0.1");
    }

    @Test
    void exactTrustedPeerUsesNearestUntrustedForwardedHop() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.1, 192.0.2.10");
        assertThat(resolver.resolve(request("10.0.0.1", "203.0.113.9, 192.0.2.10")))
                .isEqualTo("203.0.113.9");
    }

    @Test
    void cidrTrustedProxyRangeIsSupportedForIpv4() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        assertThat(resolver.resolve(request("10.7.8.9", "198.51.100.7, 10.0.0.5")))
                .isEqualTo("198.51.100.7");
        assertThat(resolver.resolve(request("11.0.0.1", "198.51.100.7"))).isEqualTo("11.0.0.1");
    }

    @Test
    void cidrTrustedProxyRangeIsSupportedForIpv6() {
        ClientIpResolver resolver = new ClientIpResolver("2001:db8::/32");
        assertThat(resolver.resolve(request("2001:db8::2", "2001:db9::1, 2001:db8::3")))
                .isEqualTo("2001:db9::1");
    }

    @Test
    void invalidForwardedHopFallsBackWithoutBecomingTheRateLimitKey() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        assertThat(resolver.resolve(request("10.0.0.1", "not-an-ip"))).isEqualTo("10.0.0.1");
        assertThat(resolver.resolve(request("10.0.0.1", "203.0.113.5, not-an-ip")))
                .isEqualTo("10.0.0.1");
    }

    @Test
    void invalidTrustedProxyConfigurationFailsFast() {
        assertThatThrownBy(() -> new ClientIpResolver("10.0.0.0/33"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClientIpResolver("proxy.internal"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
