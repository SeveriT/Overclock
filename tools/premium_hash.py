"""Unlock Premium for someone who paid: prints the hash of their Google account email.

    python tools/premium_hash.py someone@gmail.com

Add the printed hash to the `premium_email_hashes` parameter in Firebase Remote Config
(Firebase console → Remote Config), separated from the others by a comma, and publish.
Their app picks it up within 30 minutes, or at once with Settings → Premium → Already paid?.
Must match PremiumManager.premiumEmailHash() in the app.
"""
import hashlib
import sys

if len(sys.argv) < 2:
    sys.exit(__doc__)

for email in sys.argv[1:]:
    print(hashlib.sha256(("overclock-premium:" + email.strip().lower()).encode()).hexdigest())
