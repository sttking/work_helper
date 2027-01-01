"""Pure parts of quring-net-proxy: which address goes through the PC, how a request is read, how a frame is written.

Run: python3 -m unittest quvi-agent/sandbox/test_quring_net_proxy.py  (the whole proxy against the server's door is
quring-web's NetProxyScriptTest).
"""
import asyncio
import importlib.machinery
import importlib.util
import os
import struct
import unittest

_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "quring-net-proxy")
_spec = importlib.util.spec_from_loader("quring_net_proxy", importlib.machinery.SourceFileLoader("quring_net_proxy", _path))
proxy = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(proxy)

RELAY = "ws://door:8031"


class Classify(unittest.TestCase):
    def test_private_ranges_go_through_the_pc(self):
        for ip in ("10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "100.64.0.1", "100.127.255.255", "fd00::1", "::ffff:10.0.0.5"):
            self.assertEqual(proxy.classify(ip), "private", ip)

    def test_public_ones_do_not(self):
        for ip in ("8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1", "100.63.0.1", "198.18.0.1", "2606:4700::1", "::ffff:8.8.8.8"):
            self.assertEqual(proxy.classify(ip), "public", ip)

    def test_loopback_link_local_and_unspecified_are_local(self):
        for ip in ("127.0.0.1", "0.0.0.0", "0.1.2.3", "169.254.169.254", "::1", "::", "fe80::1", "[::1]"):
            self.assertEqual(proxy.classify(ip), "local", ip)

    def test_a_name_is_not_an_address(self):
        self.assertIsNone(proxy.classify("db.corp"))


class Decide(unittest.TestCase):
    def test_without_a_door_everything_is_direct(self):
        self.assertEqual(proxy.decide("10.0.0.1", "", []), "direct")

    def test_literals(self):
        self.assertEqual(proxy.decide("10.0.0.1", RELAY, []), "pc")
        self.assertEqual(proxy.decide("8.8.8.8", RELAY, []), "direct")
        self.assertEqual(proxy.decide("127.0.0.1", RELAY, []), "direct")

    def test_what_the_wall_already_opens_is_never_sent_through_the_pc(self):
        self.assertEqual(proxy.decide("10.0.0.44", RELAY, ["10.0.0.44"]), "direct")
        self.assertEqual(proxy.decide("mirror.internal", RELAY, ["mirror.internal"]), "direct")
        self.assertEqual(proxy.decide("a.mirror.internal", RELAY, ["mirror.internal"]), "direct")
        self.assertEqual(proxy.decide("xmirror.internal", RELAY, ["mirror.internal"], resolve=lambda n: ["10.0.0.1"]), "pc")

    def test_a_name_is_judged_by_every_address_it_resolves_to(self):
        self.assertEqual(proxy.decide("db.corp", RELAY, [], resolve=lambda n: ["10.0.0.1", "10.0.0.2"]), "pc")
        self.assertEqual(proxy.decide("both.corp", RELAY, [], resolve=lambda n: ["10.0.0.1", "8.8.8.8"]), "direct")
        self.assertEqual(proxy.decide("loop.corp", RELAY, [], resolve=lambda n: ["10.0.0.1", "127.0.0.1"]), "direct")

    def test_a_name_that_does_not_resolve_here_is_the_pcs_to_resolve(self):
        def fails(name):
            raise OSError("no such name")
        self.assertEqual(proxy.decide("only-on-the-vpn.corp", RELAY, [], resolve=fails), "pc")
        self.assertEqual(proxy.decide("empty.corp", RELAY, [], resolve=lambda n: []), "pc")

    def test_behind_an_upstream_only_a_private_address_is_the_pcs_and_a_name_is_not_looked_up_first(self):
        def asked(name):
            raise AssertionError("looked up")
        up = "http://provider:3128"
        self.assertEqual(proxy.decide("api.provider.example", RELAY, [], resolve=asked, upstream=up), "upstream")
        self.assertEqual(proxy.decide("8.8.8.8", RELAY, [], upstream=up), "upstream")
        self.assertEqual(proxy.decide("10.0.0.1", RELAY, [], upstream=up), "pc")
        self.assertEqual(proxy.decide("127.0.0.1", RELAY, [], upstream=up), "direct")
        self.assertEqual(proxy.decide("mirror.internal", RELAY, ["mirror.internal"], upstream=up), "direct")
        self.assertEqual(proxy.decide("10.0.0.1", "", [], upstream=up), "upstream")


class Upstream(unittest.IsolatedAsyncioTestCase):
    """One connection through the real handler, with a stand-in for the provider's proxy that lets one name out."""

    async def asyncSetUp(self):
        self.asked = []

        async def provider(reader, writer):
            head = (await reader.readuntil(b"\r\n\r\n")).decode()
            name = head.split(" ")[1]
            self.asked.append(name)
            if name != "api.provider.example:443":
                writer.write(b"HTTP/1.1 403 Forbidden\r\n\r\n")
            else:
                writer.write(b"HTTP/1.1 200 OK\r\n\r\n")
                writer.write(b"echo:" + await reader.read(100))
            await writer.drain()
            writer.close()

        async def door(reader, writer):
            self.asked.append((await reader.readuntil(b"\r\n\r\n")).decode().split(" ")[1])
            writer.write(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 3\r\n\r\noff")
            await writer.drain()
            writer.close()

        self.provider = await asyncio.start_server(provider, "127.0.0.1", 0)
        self.door = await asyncio.start_server(door, "127.0.0.1", 0)
        up = self.up = f"http://127.0.0.1:{self.provider.sockets[0].getsockname()[1]}"
        relay = self.relay = f"ws://127.0.0.1:{self.door.sockets[0].getsockname()[1]}"
        self.proxy = await asyncio.start_server(lambda r, w: proxy.handle(r, w, relay, "t", [], up), "127.0.0.1", 0)

    async def asyncTearDown(self):
        for s in (self.proxy, self.provider, self.door):
            s.close()

    async def tunnel(self, target, sent=b"", through=None):
        reader, writer = await asyncio.open_connection("127.0.0.1", (through or self.proxy).sockets[0].getsockname()[1])
        writer.write(f"CONNECT {target} HTTP/1.1\r\n\r\n".encode() + sent)
        await writer.drain()
        got = await asyncio.wait_for(reader.read(), 10)
        writer.close()
        return got

    async def test_the_providers_name_goes_out_through_its_proxy(self):
        got = await self.tunnel("api.provider.example:443", b"hello")
        self.assertTrue(got.startswith(b"HTTP/1.1 200"), got)
        self.assertTrue(got.endswith(b"echo:hello"), got)
        self.assertEqual(self.asked, ["api.provider.example:443"])

    async def test_a_private_address_goes_to_the_pc_and_never_to_the_providers_proxy(self):
        await self.tunnel("10.1.2.3:5432")
        self.assertEqual(self.asked, ["/net-relay?host=10.1.2.3&port=5432"])

    async def test_a_name_the_provider_refuses_is_offered_to_the_pc(self):
        await self.tunnel("only-on-the-vpn.invalid:443")
        self.assertEqual(self.asked, ["only-on-the-vpn.invalid:443", "/net-relay?host=only-on-the-vpn.invalid&port=443"])

    async def test_what_the_provider_refuses_and_is_not_the_pcs_goes_out_directly_as_in_any_sandbox(self):
        async def site(reader, writer):
            writer.write(b"site:" + await reader.read(100))
            await writer.drain()
            writer.close()

        server = await asyncio.start_server(site, "127.0.0.1", 0)
        port = server.sockets[0].getsockname()[1]
        for relay in (self.relay, ""):   # with the network through the PC, and in a deployment without it
            self.asked.clear()
            through = await asyncio.start_server(lambda r, w: proxy.handle(r, w, relay, "t", [], self.up), "127.0.0.1", 0)
            got = await self.tunnel(f"localhost:{port}", b"hello", through)
            self.assertTrue(got.startswith(b"HTTP/1.1 200"), got)
            self.assertTrue(got.endswith(b"site:hello"), got)
            self.assertEqual(self.asked, [f"localhost:{port}"])
            through.close()
        server.close()

    async def test_a_way_out_the_wall_does_not_give_is_said_as_a_failed_connection(self):
        closed = await asyncio.start_server(lambda r, w: None, "127.0.0.1", 0)
        port = closed.sockets[0].getsockname()[1]
        closed.close()
        await closed.wait_closed()
        self.assertTrue((await self.tunnel(f"localhost:{port}")).startswith(b"HTTP/1.1 502"))


class Reading(unittest.TestCase):
    def test_authorities(self):
        self.assertEqual(proxy.parse_authority("DB.corp:5432"), ("db.corp", 5432))
        self.assertEqual(proxy.parse_authority("[::1]:80"), ("::1", 80))
        self.assertEqual(proxy.parse_authority("example.com", 80), ("example.com", 80))
        for bad in ("", "host", "host:0", "host:70000", "host:x", "::1:80", "[::1"):
            self.assertIsNone(proxy.parse_authority(bad), bad)

    def test_a_request_head(self):
        method, target, version, headers = proxy.parse_head("GET http://h/p HTTP/1.1\r\nHost: h\r\nX: 1")
        self.assertEqual((method, target, version), ("GET", "http://h/p", "HTTP/1.1"))
        self.assertEqual(headers, [("Host", "h"), ("X", "1")])
        self.assertIsNone(proxy.parse_head("nonsense"))
        self.assertIsNone(proxy.parse_head("GET / HTTP/1.1\r\nno colon"))


class Frames(unittest.TestCase):
    def test_a_client_frame_is_masked_and_carries_its_payload(self):
        frame = proxy.encode_frame(0x2, b"hello")
        self.assertEqual(frame[0], 0x82)
        self.assertEqual(frame[1], 0x80 | 5)
        mask, body = frame[2:6], frame[6:]
        self.assertEqual(bytes(b ^ mask[i % 4] for i, b in enumerate(body)), b"hello")

    def test_lengths_use_the_two_and_eight_byte_forms(self):
        self.assertEqual(proxy.encode_frame(0x2, b"x" * 200)[1], 0x80 | 126)
        self.assertEqual(struct.unpack(">H", proxy.encode_frame(0x2, b"x" * 200)[2:4])[0], 200)
        self.assertEqual(proxy.encode_frame(0x2, b"x" * 70000)[1], 0x80 | 127)

    def test_the_refusal_is_one_plain_line(self):
        out = proxy.refusal(403, "off\nsecond line").decode()
        self.assertTrue(out.startswith("HTTP/1.1 403 Forbidden"))
        self.assertTrue(out.endswith("off second line\n"))


if __name__ == "__main__":
    unittest.main()
