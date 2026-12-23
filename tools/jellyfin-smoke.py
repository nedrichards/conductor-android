#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
# See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
"""Read-only metadata smoke test for a deliberately configured Jellyfin test account."""

import ipaddress
import json
import os
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


class SmokeFailure(Exception):
    pass


class NoRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def base_url(value, allow_http):
    try:
        address = urlsplit(value)
        if (
            address.scheme not in {"https", "http"}
            or not address.hostname
            or address.username is not None
            or address.query
            or address.fragment
            or address.port == 0
        ):
            raise ValueError
        if address.scheme == "http":
            if not allow_http:
                raise SmokeFailure("For a private IP address, HTTP requires CONDUCTOR_TEST_ALLOW_HTTP=1.")
            ip = ipaddress.ip_address(address.hostname)
            private_networks = ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "fc00::/7")
            if not any(ip in ipaddress.ip_network(network) for network in private_networks):
                raise ValueError
        return address.geturl().rstrip("/")
    except ValueError:
        raise SmokeFailure("Enter a valid Jellyfin HTTPS URL or an explicitly permitted private HTTP IP.") from None


def run():
    raw_url = os.environ.get("CONDUCTOR_TEST_URL")
    token = os.environ.get("CONDUCTOR_TEST_TOKEN")
    if not raw_url or not token:
        raise SmokeFailure("Set CONDUCTOR_TEST_URL and CONDUCTOR_TEST_TOKEN for a non-admin test account.")
    if not token.isascii() or not token.isalnum():
        raise SmokeFailure("Expected a Jellyfin user access token.")

    url = base_url(raw_url, os.environ.get("CONDUCTOR_TEST_ALLOW_HTTP") == "1")
    opener = build_opener(ProxyHandler({}), NoRedirects())

    def get(path, *, authenticated=True, **query):
        suffix = "?" + urlencode(query) if query else ""
        headers = {"Accept": "application/json"}
        if authenticated:
            headers["X-Emby-Token"] = token
        try:
            with opener.open(Request(url + "/" + path + suffix, headers=headers), timeout=10) as response:
                return json.loads(response.read(2_000_000))
        except HTTPError as error:
            raise SmokeFailure(f"{path} returned HTTP {error.code}. Redirects are disabled.") from None
        except (URLError, OSError, ValueError):
            raise SmokeFailure(f"{path} could not be read as Jellyfin JSON.") from None

    if not get("System/Info/Public", authenticated=False).get("Id"):
        raise SmokeFailure("The server did not return a Jellyfin identity.")
    user = get("Users/Me")
    if user["Policy"]["IsAdministrator"]:
        raise SmokeFailure("Use a non-admin test account.")
    views = get("UserViews", userId=user["Id"])["Items"]
    libraries = [view for view in views if view.get("CollectionType", "").lower() == "music"]
    if not libraries:
        raise SmokeFailure("The account has no accessible music library.")
    songs = get(
        "Items", userId=user["Id"], parentId=libraries[0]["Id"],
        includeItemTypes="Audio", recursive="true", limit=5,
    )["Items"]
    if not songs or len(songs) > 5 or any(song.get("Type", "").lower() != "audio" for song in songs):
        raise SmokeFailure("Expected one to five audio entries from the first music library.")
    print(f"Jellyfin smoke passed ({len(libraries)} music libraries, {len(songs)} sampled tracks).")


if __name__ == "__main__":
    try:
        run()
    except SmokeFailure as error:
        print(error, file=sys.stderr)
        sys.exit(1)
    except (AttributeError, KeyError, TypeError, ValueError):
        print("The server returned unexpected Jellyfin metadata.", file=sys.stderr)
        sys.exit(1)
