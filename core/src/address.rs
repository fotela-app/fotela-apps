//! Which server addresses the apps accept. `https://` always; plain `http://` only where the
//! traffic stays on the person's own network or inside an encrypted tunnel: a private or
//! link-local address, a `.local` name, or Tailscale's addresses (100.64.0.0/10 and
//! fd7a:115c:a1e0::/48, which fc00::/7 covers). `fotela serve` speaks no TLS of its own, so a
//! server reached on the home network or over Tailscale needs no proxy in front of it. The
//! platforms let the connection through (iOS: `NSAllowsArbitraryLoads`); this is the rule.

use crate::CoreError;
use crate::sign_in::origin_parts;
use std::net::{Ipv4Addr, Ipv6Addr};

/// Checks a server address typed by the person: `Ok` for `https://` and for `http://` to a
/// host that keeps the traffic off the internet, an error saying why otherwise.
#[uniffi::export]
pub fn check_server_address(address: String) -> Result<(), CoreError> {
    let invalid = |message: &str| CoreError::Invalid {
        message: message.into(),
    };
    let (scheme, host, _) = origin_parts(address.trim())
        .ok_or_else(|| invalid("the address must start with https:// or http://"))?;
    if scheme == "https" || plain_http_allowed(&host) {
        return Ok(());
    }
    Err(invalid(
        "http:// is only for an address on your own network or Tailscale; use https://",
    ))
}

/// Whether plain http may go to `host` (lower-case, an IPv6 address in brackets).
fn plain_http_allowed(host: &str) -> bool {
    if let Some(inside) = host.strip_prefix('[').and_then(|h| h.strip_suffix(']')) {
        return inside.parse::<Ipv6Addr>().is_ok_and(|ip| {
            ip.is_loopback() || ip.is_unique_local() || ip.is_unicast_link_local()
        });
    }
    if let Ok(ip) = host.parse::<Ipv4Addr>() {
        let [a, b, ..] = ip.octets();
        return ip.is_private()
            || ip.is_loopback()
            || ip.is_link_local()
            || (a == 100 && (64..128).contains(&b));
    }
    host.strip_suffix('.')
        .unwrap_or(host)
        .strip_suffix(".local")
        .is_some_and(|name| !name.is_empty())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ok(address: &str) -> bool {
        check_server_address(address.into()).is_ok()
    }

    #[test]
    fn https_is_accepted_for_any_host() {
        assert!(ok("https://photos.example"));
        assert!(ok("https://photos.example-tailnet.ts.net:8446"));
        assert!(ok("https://8.8.8.8"));
    }

    #[test]
    fn http_is_accepted_for_home_network_addresses() {
        assert!(ok("http://192.168.1.10:8470"));
        assert!(ok("http://10.0.0.5:8470"));
        assert!(ok("http://172.16.0.1"));
        assert!(ok("http://172.31.255.255"));
        assert!(ok("http://169.254.1.1"));
        assert!(ok("http://127.0.0.1:8470"));
        assert!(ok("http://[fe80::1]:8470"));
        assert!(ok("http://[fd00::1]"));
        assert!(ok("http://[::1]:8470"));
        assert!(ok(" http://192.168.1.10:8470/ "));
    }

    #[test]
    fn http_is_accepted_for_tailscale_addresses() {
        assert!(ok("http://100.101.102.103:8470"));
        assert!(ok("http://100.64.0.1"));
        assert!(ok("http://100.127.255.255"));
        assert!(ok("http://[fd7a:115c:a1e0::1]:8470"));
    }

    #[test]
    fn http_is_accepted_for_local_names() {
        assert!(ok("http://porch-mbp.local:8470"));
        assert!(ok("http://Porch-MBP.Local."));
        assert!(!ok("http://.local"));
    }

    #[test]
    fn http_is_refused_for_the_internet() {
        assert!(!ok("http://photos.example"));
        assert!(!ok("http://8.8.8.8"));
        assert!(!ok("http://100.63.255.255"));
        assert!(!ok("http://100.128.0.1"));
        assert!(!ok("http://172.32.0.1"));
        assert!(!ok("http://[2001:db8::1]"));
        assert!(!ok("http://photos.example-tailnet.ts.net:8470"));
        assert!(!ok("http://local"));
        assert!(!ok("http://evil.local.example"));
    }

    #[test]
    fn an_address_that_is_not_http_or_https_is_refused() {
        assert!(!ok("ftp://192.168.1.10"));
        assert!(!ok("192.168.1.10:8470"));
        assert!(!ok("http://"));
        assert!(!ok("http://user@192.168.1.10"));
    }
}
