#!/usr/bin/env python3
# K2GO-626: unit tests of tools/rootfs-builder/nginx_log_privacy.py, the bake check that the nginx
# access log cannot identify a user. Each test writes a small rootfs tree with an nginx config.
import contextlib
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
import nginx_log_privacy  # noqa: E402

# The K2GO-559 format, as patch 0010 (K2GO-624) renders it.
AWSTATS_CLEAN = """    log_format awstats
    '- - $remote_user [$time_local] "$request" '
    '$status $body_bytes_sent "$http_referer" '
    '"-" "-"';
"""
# IIAB master with no patch.
AWSTATS_UPSTREAM = """    log_format awstats
    '$remote_addr - $remote_user [$time_local] "$request" '
    '$status $body_bytes_sent "$http_referer" '
    '"$http_user_agent" "$http_x_forwarded_for"';
"""
# The change of the old patch text on IIAB master: the IP and the User-Agent go, the
# X-Forwarded-For header stays.
AWSTATS_OLD_PATCH = """    log_format awstats
    '- - $remote_user [$time_local] "$request" '
    '$status $body_bytes_sent "$http_referer" '
    '"-" "$http_x_forwarded_for"';
"""

NGINX_CONF = """user www-data;
pid /run/nginx.pid;
include /etc/nginx/modules-enabled/*.conf;

events {
    worker_connections 768;
}

http {
    include /etc/nginx/mime.types;
    # log_format note '$remote_addr';  (a comment is not config)
%(awstats)s
    access_log /var/log/nginx/access.log awstats;
    error_log /var/log/nginx/error.log;

    log_format scripts '$request > $document_root$fastcgi_script_name $fastcgi_path_info';
    access_log /var/log/nginx/scripts.log scripts;
%(extra)s
    map $http_upgrade $connection_upgrade {
        default upgrade;
        ''      close;
    }

    include /etc/nginx/server.conf;
    include /etc/nginx/sites-enabled/*.conf;
}
"""

SERVER_CONF = """server {
    listen 80 default_server;
    include /etc/nginx/conf.d/*;
    location = /favicon.ico { access_log off; log_not_found off; }
}
"""

# A proxy header with the client address is not a log.
DASH_CONF = """location /k2go-api/ {
    proxy_pass http://127.0.0.1:4000/api/;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
}
"""


class NginxLogPrivacyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.write("etc/nginx/mime.types", "types { text/html html; }\n")
        self.write("etc/nginx/server.conf", SERVER_CONF)
        self.write("etc/nginx/conf.d/dash-node-nginx.conf", DASH_CONF)
        os.makedirs(os.path.join(self.root, "etc/nginx/modules-enabled"))
        os.makedirs(os.path.join(self.root, "etc/nginx/sites-enabled"))

    def tearDown(self):
        self.tmp.cleanup()

    def write(self, rel, text):
        path = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(text)

    def conf(self, awstats=AWSTATS_CLEAN, extra=""):
        self.write("etc/nginx/nginx.conf", NGINX_CONF % {"awstats": awstats, "extra": extra})

    def run_check(self):
        checker = nginx_log_privacy.Checker(self.root, "/etc/nginx/nginx.conf")
        checked = checker.run()
        return checked, checker.findings

    def assert_fails(self, *needles):
        checked, findings = self.run_check()
        self.assertTrue(findings, "expected a finding")
        text = "\n".join(findings)
        for needle in needles:
            self.assertIn(needle, text)
        return text

    def test_patched_config_passes(self):
        self.conf()
        checked, findings = self.run_check()
        self.assertEqual(findings, [])
        self.assertEqual(checked, 2)   # access.log and scripts.log; "off" is not counted

    def test_upstream_config_fails(self):
        self.conf(AWSTATS_UPSTREAM)
        self.assert_fails("$http_user_agent", "$http_x_forwarded_for", "$remote_addr", "awstats")

    def test_old_patch_text_on_new_upstream_fails(self):
        self.conf(AWSTATS_OLD_PATCH)
        text = self.assert_fails("$http_x_forwarded_for")
        self.assertNotIn("$remote_addr", text)

    def test_old_upstream_literal_field_passes(self):
        # Before 2026-12-09 IIAB logged the literal text "http_x_forwarded_for", not the header.
        self.conf(AWSTATS_CLEAN.replace('"-" "-"', '"-" "http_x_forwarded_for"'))
        self.assertEqual(self.run_check()[1], [])

    def test_access_log_with_no_format_uses_combined(self):
        self.conf(extra="    access_log /var/log/nginx/other.log;\n")
        self.assert_fails("other.log", "combined", "$remote_addr", "$http_user_agent")

    def test_access_log_parameters_are_not_a_format(self):
        self.conf(extra="    access_log /var/log/nginx/other.log buffer=32k;\n")
        self.assert_fails("combined")
        self.conf(extra="    access_log /var/log/nginx/other.log gzip flush=5m;\n")
        self.assert_fails("combined")

    def test_access_log_in_an_included_file_fails(self):
        self.conf()
        self.write("etc/nginx/conf.d/kiwix.conf",
                   "log_format ip '$remote_addr $request';\n"
                   "location /kiwix/ { access_log /var/log/nginx/kiwix.log ip; }\n")
        self.assert_fails("/etc/nginx/conf.d/kiwix.conf:2", "$remote_addr")

    def test_site_symlink_resolves_inside_the_root(self):
        self.conf()
        self.write("etc/nginx/sites-available/box.conf",
                   "server { listen 81; access_log /var/log/nginx/box.log; }\n")
        link = os.path.join(self.root, "etc/nginx/sites-enabled/box.conf")
        try:
            os.symlink("/etc/nginx/sites-available/box.conf", link)
        except (OSError, NotImplementedError):
            self.skipTest("this system cannot make symlinks")
        self.assert_fails("box.log", "combined")

    def test_hidden_file_is_not_included(self):
        self.conf()
        self.write("etc/nginx/conf.d/.old.conf", "access_log /var/log/nginx/old.log;\n")
        self.assertEqual(self.run_check()[1], [])

    def test_braced_variable_fails(self):
        self.conf(AWSTATS_CLEAN.replace("'- - $remote_user", "'${remote_addr} - $remote_user"))
        self.assert_fails("$remote_addr")

    def test_variable_made_from_the_address_fails(self):
        self.conf(extra="    map $remote_addr $who { default $remote_addr; }\n"
                        "    log_format who '$who $request';\n"
                        "    access_log /var/log/nginx/who.log who;\n")
        self.assert_fails("$who")

    def test_variable_in_the_log_path_fails(self):
        self.conf(extra="    access_log /var/log/nginx/$remote_addr.log awstats;\n")
        self.assert_fails("path", "$remote_addr")

    def test_undefined_format_fails(self):
        self.conf(extra="    access_log /var/log/nginx/x.log nosuch;\n")
        self.assert_fails("nosuch", "not defined")

    def test_escape_parameter_is_not_part_of_the_format(self):
        self.conf(extra="    log_format js escape=json '{\"r\":\"$request\"}';\n"
                        "    access_log /var/log/nginx/js.log js;\n")
        self.assertEqual(self.run_check()[1], [])

    def test_http_block_with_no_access_log_fails(self):
        self.write("etc/nginx/nginx.conf", "events {}\nhttp { include /etc/nginx/mime.types; }\n")
        self.assert_fails("no access_log", "combined")

    def test_missing_config_fails(self):
        self.assert_fails("cannot read /etc/nginx/nginx.conf")

    def test_missing_named_include_fails(self):
        self.conf(extra="    include /etc/nginx/nosuch.conf;\n")
        self.assert_fails("cannot read /etc/nginx/nosuch.conf")

    def test_broken_syntax_fails(self):
        self.write("etc/nginx/nginx.conf", "http { access_log /x combined;\n")
        self.assert_fails("unexpected end of file")

    def test_command_line_exit_codes(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.conf()
            self.assertEqual(nginx_log_privacy.main(["--root", self.root]), 0)
            self.conf(AWSTATS_UPSTREAM)
            self.assertEqual(nginx_log_privacy.main(["--root", self.root]), 1)
        self.assertIn("FAIL /etc/nginx/nginx.conf:", out.getvalue())


if __name__ == "__main__":
    unittest.main(verbosity=2)
