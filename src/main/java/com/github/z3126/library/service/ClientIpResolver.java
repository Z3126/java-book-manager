package com.github.z3126.library.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 解析用于限流的客户端 IP。
 * 默认不信任任何转发头（trusted-proxies 为空），直接使用 TCP 对端地址；
 * 只有直连对端在 trusted-proxies（IP 或 CIDR）白名单内时，才从右向左解析 X-Forwarded-For，
 * 取第一个不受信任的合法 IP 地址；非法转发值不会成为限流键。
 */
@Component
public class ClientIpResolver {

    private static final Pattern IPV4_LITERAL = Pattern.compile("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$");
    private static final Pattern IPV6_LITERAL = Pattern.compile("^[0-9a-f:.]+$");

    private final List<IpRange> trustedProxies;

    public ClientIpResolver(@Value("${app.security.trusted-proxies:}") String trustedProxies) {
        List<IpRange> ranges = new ArrayList<>();
        if (trustedProxies != null) {
            for (String raw : Arrays.asList(trustedProxies.split(","))) {
                String entry = raw.trim();
                if (!entry.isEmpty()) {
                    ranges.add(IpRange.parse(entry));
                }
            }
        }
        this.trustedProxies = List.copyOf(ranges);
    }

    public String resolve(HttpServletRequest request) {
        String peer = normalize(request.getRemoteAddr());
        if (peer.isEmpty()) {
            return "unknown";
        }
        InetAddress peerAddress = parseLiteral(peer);
        if (peerAddress == null || !isTrusted(peerAddress)) {
            return peer;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return peer;
        }
        String[] hops = forwarded.split(",");
        String candidate = peer;
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = normalize(hops[i]);
            InetAddress hopAddress = parseLiteral(hop);
            if (hopAddress == null) {
                return candidate;
            }
            candidate = hop;
            if (!isTrusted(hopAddress)) {
                return hop;
            }
        }
        return candidate;
    }

    private boolean isTrusted(InetAddress address) {
        byte[] bytes = address.getAddress();
        for (IpRange range : trustedProxies) {
            if (range.matches(bytes)) {
                return true;
            }
        }
        return false;
    }

    /** 只解析 IP 字面量；绝不把转发头里的字符串交给会做 DNS 查询的解析逻辑。 */
    private static InetAddress parseLiteral(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            if (IPV4_LITERAL.matcher(value).matches()) {
                String[] octets = value.split("\\.");
                for (String octet : octets) {
                    if (octet.length() > 1 && octet.startsWith("0") && !"0".equals(octet)) {
                        // 保留十进制字面量语义，同时避免不同解析器对前导零的分歧。
                        return null;
                    }
                    if (Integer.parseInt(octet) > 255) {
                        return null;
                    }
                }
                return InetAddress.getByName(value);
            }
            if (value.contains(":") && IPV6_LITERAL.matcher(value).matches()) {
                return InetAddress.getByName(value);
            }
        } catch (UnknownHostException | NumberFormatException invalid) {
            return null;
        }
        return null;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.trim().toLowerCase();
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return normalized;
    }

    private record IpRange(byte[] network, int prefixLength) {

        private static IpRange parse(String entry) {
            int slash = entry.indexOf('/');
            if (slash != entry.lastIndexOf('/')) {
                throw invalidConfiguration(entry);
            }
            String addressPart = slash >= 0 ? entry.substring(0, slash) : entry;
            InetAddress address = parseLiteral(normalize(addressPart));
            if (address == null) {
                throw invalidConfiguration(entry);
            }
            byte[] bytes = address.getAddress();
            int maxBits = bytes.length * 8;
            int prefix = maxBits;
            if (slash >= 0) {
                String prefixText = entry.substring(slash + 1);
                if (!prefixText.matches("[0-9]{1,3}")) {
                    throw invalidConfiguration(entry);
                }
                prefix = Integer.parseInt(prefixText);
                if (prefix > maxBits) {
                    throw invalidConfiguration(entry);
                }
            }
            return new IpRange(bytes, prefix);
        }

        private boolean matches(byte[] candidate) {
            if (candidate == null || candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (network[i] != candidate[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (network[fullBytes] & mask) == (candidate[fullBytes] & mask);
            }
            return true;
        }

        private static IllegalArgumentException invalidConfiguration(String entry) {
            return new IllegalArgumentException("app.security.trusted-proxies 含非法地址或 CIDR: " + entry);
        }
    }
}
