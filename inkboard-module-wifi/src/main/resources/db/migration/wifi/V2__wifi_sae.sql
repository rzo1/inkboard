-- Wi-Fi QR widget, adversary round 1 (2026-12-19): security 'SAE' for WPA3-only networks (QR field T:SAE).
ALTER TABLE wifi_network DROP CONSTRAINT ck_wifi_network_security;
ALTER TABLE wifi_network ADD CONSTRAINT ck_wifi_network_security
    CHECK (security IN ('WPA', 'SAE', 'WEP', 'nopass'));
