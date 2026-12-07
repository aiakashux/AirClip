# AirClip support and launch action list

Recorded 7 December 2026 from the user's pasted side-chat response. This is a task list, not a record that accounts, payouts, posts, or analytics integrations have been completed. Recheck third-party terms and community rules when acting on them.

## Before a public release

- [ ] Resolve the peer-authentication and control-message release gate in [the security audit](audits/2026-10-22-security-readiness.md): prove possession of the paired private key, authenticate control frames, and test impersonation, replay, and revocation on controlled devices.
- [ ] Finish signed Mac and Android builds, fresh-install and upgrade checks, and the download/update flow in [the direct-distribution plan](DIRECT_DISTRIBUTION_PLAN.md).
- [ ] Verify the Mac-to-Android and Android-to-Mac demo with real devices before publishing claims about automatic transfer, privacy, and reconnection.

## Voluntary support

- [ ] Create a Patreon creator page with an optional **Support AirClip** monthly membership. Keep the app usable without payment.
- [ ] In Patreon Billing and payouts, use the actual country of residence and check whether the Bangladesh bank-transfer route is offered for this account. Complete identity and tax onboarding directly with Patreon.
- [ ] After genuine contributions meet the displayed minimum and hold period, make a small real payout. Confirm the BDT deposit, fees, and bank reference before calling the route tested.
- [ ] Add a restrained Support AirClip link to the website and the app's About/Settings area after the payout route works. Explain that support is voluntary and what it helps pay for.
- [ ] Decide whether a **one-time tip** route is needed. The pasted research established Patreon primarily as a recurring route, not a verified one-time tip solution. Recheck platform payout eligibility before adding Ko-fi or Buy Me a Coffee; do not treat a receiving account or card as proof of eligibility.

Reference from the pasted chat: [Patreon payout guide](https://support.patreon.com/hc/en-gb/articles/39694936541965-Payout-guide-for-creators-outside-the-US), [payout setup](https://support.patreon.com/hc/en-gb/articles/115004029783-Adding-your-payout-details), [Buy Me a Coffee payout countries](https://help.buymeacoffee.com/en/articles/6258038-supported-countries-for-payouts-on-buy-me-a-coffee).

## Reach the first users

- [ ] Position AirClip for people who use a **Mac and an Android phone**. Draft the landing-page promise around moving text, links, and screenshots without sending them to oneself; describe the actual Android Share/Send steps.
- [ ] Record a short real-device demo of install, pairing, transfer in both directions, and reconnecting. Use invented content and show the real number of steps.
- [ ] Compare setup, reliability, privacy explanations, and transfer flow with LocalSend, KDE Connect, and dedicated clipboard tools. Use community discussions as research leads, not as proof that competitors always fail.
- [ ] Recruit a small group of Mac/Android users for fresh-install observation and feedback. Fix recurring installation and pairing problems before a wider launch.
- [ ] Recheck current posting rules immediately before using r/macapps, r/androidapps, or Show HN. Disclose that you built AirClip, link to the official download page, and avoid posting in another developer's launch thread. The side-chat's subreddit guidance may change or conflict with later moderation updates.

The existing [landing-page plan](LAUNCH_WEBSITE_PLAN.md) has the page structure, download/help pages, and launch sequence. Discussion links and rule references are preserved in the pasted side-chat attachment, not treated here as standing permission to post.

## Measure without collecting clipboard content

- [ ] Separate **visits**, **download clicks**, **release-asset downloads**, **successful pairing**, **first transfer**, and **active use** in any report. Clicks and download counts are not unique installs or daily active users.
- [ ] Add campaign tags to launch links and count website download-button clicks if website analytics is enabled. Save GitHub release-asset download counts daily if a trend is wanted.
- [ ] Review the existing optional Mac/Android aggregate analytics and server-log endpoint before extending them. They currently have no durable dashboard or reliable daily-active count.
- [ ] **Choose an analytics model before implementation.** The existing [product metrics plan](PRODUCT_VALUE_AND_METRICS_PLAN.md) recommends local counters, aggregate download totals, and voluntary summary exports for the first release. The pasted side chat proposes Plausible plus PostHog and a persistent random installation ID. That would be a materially different privacy design, so do not add it by default.
- [ ] If remote retention measurement is later chosen, require explicit consent and update [the privacy analytics specification](PRIVACY_ANALYTICS.md). Label the result **active consenting installations**, not users. Disable automatic capture and session recordings; send no search queries, clipboard content, filenames, URLs, hashes, device identifiers, or exact activity timelines.

## Decisions to make

1. Is recurring Patreon support sufficient for launch, or is a verified one-time tip route required?
2. Are local usage statistics plus website/download counts enough for the first release, or is opt-in remote retention measurement worth the privacy and maintenance cost?
3. Which launch communities and countries are in scope after signing, security, and onboarding tests pass?
