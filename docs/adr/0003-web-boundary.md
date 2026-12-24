# ADR 0003: Local web boundary

## Status

Accepted.

## Context

Operators need to inspect orders and their transitions without accessing databases or Kafka directly.

## Decision

Serve the React application as a static Nginx image. Proxy documented API paths to their owning services on the Compose network. Use server-sent events for order updates, with persisted snapshots and bounded polling for recovery. The development server uses equivalent local proxy routes.

## Consequences

The browser uses one origin and does not receive database or broker credentials. The proxy disables buffering for the order stream and resolves service addresses through Docker DNS. Streams are best effort and can disconnect. Browser history is reconstructed from the service snapshot.

The local stack binds published ports to loopback. It does not provide user authentication or authorization. A public deployment needs identity, access controls, TLS, secret management and operational hardening. See [Web integration testing](../web-testing.md).
