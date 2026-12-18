# Yuno Shield: design and safety boundaries

## Purpose
Yuno Shield is a local-first safety layer for comments. It has two distinct modes:
- **Viewer mode:** filters only on this device. It must never alter the creator's channel or hide content for other viewers.
- **Channel-owner mode:** classifies comments for the authenticated channel owner and places risky items in a review queue. Publishing, rejecting, deleting, or banning must require an explicit human action and valid channel authorization.

## Privacy defaults
- Comment text is processed on-device.
- No comment text, account identity, viewing history, or risk assessment is sent to Yuno servers.
- Custom blocked terms and filter preferences stay local.
- Exporting a report or sharing examples requires a separate, explicit user action and a clear preview.
- No hidden surveillance, background capture of private messages, or collection of children's conversations from other apps.

## Detection model
The first implementation is a deterministic, conservative rules engine. It can identify a few explicit patterns, but it is not a trained grooming detector. Grooming is a sequence of behavior and context, not a keyword. Signals such as secrecy, isolation from trusted adults/friends, requests to move to private channels, coercion, and sexual requests should be evaluated across a conversation only when the user has legitimately provided that context.

The engine must return reasons and uncertainty, never a verdict about a real person. A possible-risk signal is not proof, and must not be labelled as a person being a predator or paedophile.

## Fiction, criticism, and harassment
- Fictional depictions, roleplay, fanfiction, and discussion of fictional characters must not automatically be treated as real-world abuse.
- Criticism, reporting, and evidence-based analysis are not harassment merely because they are negative.
- Threats, targeted abuse, dehumanization, and calls for violence can be filtered independently of whether the topic is fictional.
- Context markers in this initial rules engine are only a weak safeguard. A later contextual model must inspect surrounding text and keep an explicit "uncertain" state.

## Human review and action limits
- Viewer mode may show, soften, or hide a comment locally.
- Channel-owner mode may recommend holding a comment for review, but must not automatically delete comments, ban users, report accounts, or contact authorities.
- A human must inspect the original context before taking a moderation action.
- The system must offer an easy way to restore a hidden comment and report false positives.

## Implementation stages
1. Local filter engine and explicit mode model (this branch's initial foundation).
2. Compose settings and comment-row integration, with local persistence and a visible review queue.
3. Authorized YouTube channel-owner moderation through supported APIs, after OAuth scope review and explicit confirmation.
4. Contextual on-device model only after a representative, consented evaluation dataset and a false-positive/false-negative review.
5. Optional community ratings and channel research as a separate module. Community scores must not be used to label people as criminals.

## Known limitations
The initial engine uses a small phrase list. It will miss paraphrases, slang, coded language, multilingual nuance, sarcasm, and multi-message patterns. It can also flag benign text. It is a prototype foundation, not a child-safety guarantee and not a substitute for platform reporting, trusted adults, or emergency services.
