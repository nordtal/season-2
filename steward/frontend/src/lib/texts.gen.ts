/** The values each of Steward's texts takes; written by `./gradlew :steward:generateApiTypes`. */
import type { Arg } from "@/lib/texts"

export type TextArgs = {
  "alert.age": {
    subject: Arg["text"]
    hours: Arg["number"]
    limit: Arg["number"]
  }
  "alert.channel-seen": {
    channel: Arg["text"]
  }
  "alert.claimed": {
    payment: Arg["text"]
    amount: Arg["money"]
    reference: Arg["text"]
  }
  "alert.clear": {
    type: Arg["choice"]
  }
  "alert.dead-pack": Record<string, never>
  "alert.disk": Record<string, never>
  "alert.disk-use": {
    percent: Arg["number"]
    threshold: Arg["number"]
  }
  "alert.dm": Record<string, never>
  "alert.docker-state": {
    service: Arg["text"]
    state: Arg["text"]
  }
  "alert.exit-code": {
    service: Arg["text"]
    code: Arg["number"]
  }
  "alert.failed-for": {
    person: Arg["mention"]
    error: Arg["text"]
  }
  "alert.failed-in": {
    channel: Arg["text"]
    error: Arg["text"]
  }
  "alert.failed-once": {
    service: Arg["text"]
  }
  "alert.health-fails": {
    service: Arg["text"]
  }
  "alert.language-not-kept": Record<string, never>
  "alert.level": {
    level: Arg["choice"]
  }
  "alert.link-failed": Record<string, never>
  "alert.link-refused": Record<string, never>
  "alert.lock-not-kept": Record<string, never>
  "alert.lock-without-channel": Record<string, never>
  "alert.map-render-failed": Record<string, never>
  "alert.map-render-failed-detail": {
    reason: Arg["text"]
  }
  "alert.memory": Record<string, never>
  "alert.memory-use": {
    percent: Arg["number"]
    threshold: Arg["number"]
  }
  "alert.missing": {
    subject: Arg["text"]
  }
  "alert.no-archive": Record<string, never>
  "alert.no-backup": Record<string, never>
  "alert.no-dump": Record<string, never>
  "alert.no-offsite": Record<string, never>
  "alert.no-services": Record<string, never>
  "alert.no-tier": {
    payment: Arg["text"]
    amount: Arg["money"]
    reference: Arg["text"]
  }
  "alert.nobody-locked": Record<string, never>
  "alert.none-adopted": Record<string, never>
  "alert.not-compared": Record<string, never>
  "alert.not-open": {
    payment: Arg["text"]
    amount: Arg["money"]
    reference: Arg["text"]
    status: Arg["choice"]
  }
  "alert.not-running": {
    service: Arg["text"]
  }
  "alert.offered-pack": {
    url: Arg["text"]
  }
  "alert.old-archive": Record<string, never>
  "alert.old-dump": Record<string, never>
  "alert.old-offsite": Record<string, never>
  "alert.older-image": {
    count: Arg["number"]
  }
  "alert.older-on": {
    services: Arg["list"]
    count: Arg["number"]
  }
  "alert.payment": Record<string, never>
  "alert.purchase-failed": Record<string, never>
  "alert.refused": {
    reference: Arg["text"]
    refusal: Arg["choice"]
  }
  "alert.restarted-by-docker": {
    service: Arg["text"]
    count: Arg["number"]
  }
  "alert.restarting": {
    service: Arg["text"]
  }
  "alert.role-ambiguous": {
    name: Arg["text"]
  }
  "alert.role-not-changed": {
    role: Arg["choice"]
    given: Arg["choice"]
  }
  "alert.role-not-created": {
    name: Arg["text"]
  }
  "alert.run": {
    run: Arg["number"]
  }
  "alert.seen-through": {
    holder: Arg["text"]
  }
  "alert.several": Record<string, never>
  "alert.show-start-channel": Record<string, never>
  "alert.start-channel-hidden": Record<string, never>
  "alert.step": {
    kind: Arg["message"]
    why: Arg["message"]
  }
  "alert.step-on": {
    kind: Arg["message"]
    service: Arg["text"]
    why: Arg["message"]
  }
  "alert.to": {
    person: Arg["mention"]
  }
  "alert.unhealthy": {
    service: Arg["text"]
  }
  "alert.unknown-reference": {
    payment: Arg["text"]
    amount: Arg["money"]
    reference: Arg["text"]
  }
  "alert.words": {
    text: Arg["text"]
  }
  "check.block.no-case": {
    block: Arg["text"]
    name: Arg["text"]
    constant: Arg["text"]
    cases: Arg["list"]
  }
  "check.block.no-value": {
    block: Arg["text"]
    name: Arg["text"]
    offered: Arg["list"]
  }
  "check.block.other-kind": {
    block: Arg["text"]
    name: Arg["text"]
    kind: Arg["text"]
    given: Arg["text"]
  }
  "check.block.unbound": {
    block: Arg["text"]
    name: Arg["text"]
    offered: Arg["list"]
  }
  "check.block.unknown": {
    block: Arg["text"]
  }
  "check.contraction": {
    word: Arg["text"]
  }
  "check.synonym": {
    word: Arg["text"]
    term: Arg["text"]
  }
  "check.syntax.attribute-missing": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.binding-incomplete": {
    block: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.binding-twice": {
    block: Arg["text"]
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.block-in-argument": {
    at: Arg["number"]
  }
  "check.syntax.block-not-closed": {
    block: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.block-unnamed": {
    at: Arg["number"]
  }
  "check.syntax.case-never-closed": {
    at: Arg["number"]
  }
  "check.syntax.case-not-opened": {
    case: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.case-twice": {
    name: Arg["text"]
    case: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.case-unnamed": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.choice-in-argument": {
    at: Arg["number"]
  }
  "check.syntax.choice-never-closed": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.closes-nothing": {
    at: Arg["number"]
  }
  "check.syntax.comma-after-name": {
    at: Arg["number"]
  }
  "check.syntax.comma-before-cases": {
    at: Arg["number"]
  }
  "check.syntax.kind-missing": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.opens-nothing": {
    at: Arg["number"]
  }
  "check.syntax.other-missing": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.style-missing": {
    name: Arg["text"]
    kind: Arg["text"]
    at: Arg["number"]
  }
  "check.syntax.value-not-closed": {
    name: Arg["text"]
    at: Arg["number"]
  }
  "check.tag.closes-nothing": {
    tag: Arg["text"]
  }
  "check.tag.closes-other": {
    tag: Arg["text"]
    open: Arg["text"]
  }
  "check.tag.line-break-on-one-line": {
    tag: Arg["text"]
  }
  "check.tag.link-shows-address": {
    name: Arg["text"]
  }
  "check.tag.never-closed": {
    tag: Arg["text"]
  }
  "check.tag.packaged-colour": {
    tag: Arg["text"]
    tones: Arg["list"]
  }
  "check.tag.unknown": {
    tag: Arg["text"]
  }
  "check.tag.unknown-action": {
    action: Arg["text"]
    actions: Arg["list"]
  }
  "check.tag.unquoted-value": {
    name: Arg["text"]
    tag: Arg["text"]
  }
  "check.tag.value-in-argument": {
    name: Arg["text"]
    tag: Arg["text"]
  }
  "check.too-long": {
    length: Arg["number"]
    limit: Arg["number"]
  }
  "check.value.no-kind": {
    name: Arg["text"]
    kind: Arg["text"]
    kinds: Arg["list"]
  }
  "check.value.no-style": {
    name: Arg["text"]
    style: Arg["text"]
    kind: Arg["text"]
    styles: Arg["list"]
  }
  "check.value.other-kind": {
    name: Arg["text"]
    kind: Arg["text"]
    written: Arg["text"]
  }
  "check.value.plural-case": {
    name: Arg["text"]
    case: Arg["text"]
    cases: Arg["list"]
  }
  "check.value.plural-on": {
    name: Arg["text"]
    kind: Arg["text"]
  }
  "check.value.select-on": {
    name: Arg["text"]
    kind: Arg["text"]
  }
  "check.value.styleless": {
    name: Arg["text"]
    style: Arg["text"]
    kind: Arg["text"]
  }
  "check.value.unknown": {
    name: Arg["text"]
    offered: Arg["list"]
  }
  "check.value.unshown": {
    role: Arg["text"]
  }
  "journal.action": {
    action: Arg["choice"]
  }
  "journal.add-authenticator": Record<string, never>
  "journal.add-plugin": {
    service: Arg["text"]
    artifact: Arg["text"]
  }
  "journal.admin-root": Record<string, never>
  "journal.announce": {
    languages: Arg["list"]
  }
  "journal.cancel-payment": {
    reference: Arg["text"]
  }
  "journal.cancel-run": {
    run: Arg["number"]
    kind: Arg["choice"]
  }
  "journal.choose-backup-account": {
    series: Arg["choice"]
    email: Arg["text"]
  }
  "journal.clear-backup-account": {
    series: Arg["choice"]
  }
  "journal.close-season": {
    from: Arg["instant"]
  }
  "journal.close-season-because": {
    from: Arg["instant"]
    reason: Arg["text"]
  }
  "journal.complete-objective": {
    objective: Arg["text"]
  }
  "journal.complete-objective-in": {
    milestone: Arg["text"]
    objective: Arg["text"]
  }
  "journal.connect-backup-account": {
    email: Arg["text"]
    folder: Arg["text"]
  }
  "journal.console": {
    service: Arg["text"]
    command: Arg["text"]
  }
  "journal.delete-stray-announcement": {
    title: Arg["text"]
    channel: Arg["text"]
  }
  "journal.disconnect-backup-account": {
    email: Arg["text"]
  }
  "journal.download-backup": {
    archive: Arg["text"]
    size: Arg["message"]
  }
  "journal.download-backup-unsized": {
    archive: Arg["text"]
  }
  "journal.download-recovery-file": {
    series: Arg["choice"]
    email: Arg["text"]
  }
  "journal.enforce-pack": Record<string, never>
  "journal.exempt-pack": Record<string, never>
  "journal.forget-every-factor": {
    keys: Arg["number"]
    authenticator: Arg["choice"]
    sessions: Arg["number"]
  }
  "journal.grant-access": {
    days: Arg["number"]
    until: Arg["instant"]
  }
  "journal.grant-admin": Record<string, never>
  "journal.held-key-for": {
    label: Arg["text"]
    unlocked: Arg["choice"]
    hold: Arg["duration"]
  }
  "journal.launch-now": {
    moved: Arg["number"]
  }
  "journal.launch-now-because": {
    moved: Arg["number"]
    reason: Arg["text"]
  }
  "journal.link": Record<string, never>
  "journal.link-codes-exhausted": Record<string, never>
  "journal.register-key": {
    label: Arg["text"]
  }
  "journal.remove-announcement": {
    languages: Arg["list"]
    count: Arg["number"]
  }
  "journal.remove-authenticator": {
    keys: Arg["number"]
  }
  "journal.remove-key": {
    label: Arg["text"]
    left: Arg["number"]
  }
  "journal.remove-plugin": {
    run: Arg["number"]
    service: Arg["text"]
    artifact: Arg["text"]
  }
  "journal.remove-stack": {
    item: Arg["text"]
    amount: Arg["number"]
  }
  "journal.rename-key": {
    label: Arg["text"]
  }
  "journal.request-restore": {
    run: Arg["number"]
    archive: Arg["text"]
  }
  "journal.request-run": {
    run: Arg["number"]
    kind: Arg["choice"]
    services: Arg["list"]
    count: Arg["number"]
  }
  "journal.reset-track": Record<string, never>
  "journal.reset-track-because": {
    reason: Arg["text"]
  }
  "journal.resolve-pack-offer": Record<string, never>
  "journal.resolve-pack-offer-for-run": {
    run: Arg["number"]
  }
  "journal.revoke-access": {
    grants: Arg["number"]
  }
  "journal.revoke-admin": {
    below: Arg["list"]
    count: Arg["number"]
  }
  "journal.save-messages": {
    bundle: Arg["text"]
  }
  "journal.save-settings": {
    service: Arg["text"]
    group: Arg["text"]
  }
  "journal.set-alert-preference": {
    alert: Arg["choice"]
    channel: Arg["choice"]
    enabled: Arg["choice"]
  }
  "journal.set-aura": {
    aura: Arg["number"]
  }
  "journal.set-launch-date": {
    to: Arg["instant"]
    moved: Arg["number"]
  }
  "journal.set-launch-date-because": {
    to: Arg["instant"]
    moved: Arg["number"]
    reason: Arg["text"]
  }
  "journal.set-maintenance": {
    on: Arg["choice"]
  }
  "journal.set-maintenance-because": {
    on: Arg["choice"]
    reason: Arg["text"]
  }
  "journal.set-playtime": {
    seconds: Arg["duration"]
  }
  "journal.set-spins": {
    spins: Arg["number"]
  }
  "journal.settle": {
    reference: Arg["text"]
    matched: Arg["choice"]
    days: Arg["number"]
    ordered: Arg["number"]
    received: Arg["money"]
    donation: Arg["money"]
  }
  "journal.settle-by-hand": {
    reference: Arg["text"]
    days: Arg["number"]
    ordered: Arg["number"]
    donation: Arg["money"]
  }
  "journal.settle-with-note": {
    reference: Arg["text"]
    received: Arg["money"]
    days: Arg["number"]
    note: Arg["text"]
  }
  "journal.start-game": Record<string, never>
  "journal.switch-mode": {
    from: Arg["choice"]
    to: Arg["choice"]
  }
  "journal.switch-mode-because": {
    from: Arg["choice"]
    to: Arg["choice"]
    reason: Arg["text"]
  }
  "journal.unlink": {
    selfService: Arg["choice"]
  }
  "journal.unlock-milestone": {
    milestone: Arg["text"]
  }
  "journal.used-authenticator": {
    hold: Arg["duration"]
  }
  "journal.web-push-subscribe": Record<string, never>
  "journal.web-push-test": {
    alert: Arg["choice"]
  }
  "journal.web-push-unsubscribe": Record<string, never>
  "report.no-build": {
    artefact: Arg["text"]
    minecraft: Arg["text"]
    loader: Arg["text"]
  }
  "report.no-source": {
    artefact: Arg["text"]
  }
  "report.not-mounted": {
    directory: Arg["text"]
  }
  "report.release-jar-without-digest": {
    release: Arg["text"]
    jar: Arg["text"]
  }
  "report.release-unread": {
    repo: Arg["text"]
    error: Arg["text"]
  }
  "report.release-without-jar": {
    release: Arg["text"]
    artefact: Arg["text"]
  }
  "report.size": {
    amount: Arg["number"]
    unit: Arg["choice"]
  }
  "report.velocity-ahead": {
    version: Arg["text"]
    api: Arg["text"]
  }
  "report.words": {
    text: Arg["text"]
  }
  "run.archive-saved": {
    file: Arg["text"]
    size: Arg["message"]
    took: Arg["duration"]
    verified: Arg["choice"]
  }
  "run.archives-pruned": {
    count: Arg["number"]
    rule: Arg["choice"]
  }
  "run.artefact": {
    artefact: Arg["text"]
  }
  "run.cache-freed": {
    freed: Arg["message"]
  }
  "run.exit-code": {
    code: Arg["number"]
  }
  "run.image": {
    artefact: Arg["text"]
    image: Arg["choice"]
  }
  "run.images-removed": {
    images: Arg["number"]
    freed: Arg["message"]
  }
  "run.kind": {
    kind: Arg["choice"]
  }
  "run.moved": {
    artefact: Arg["text"]
    from: Arg["text"]
    to: Arg["text"]
  }
  "run.offsite": {
    snapshot: Arg["text"]
    added: Arg["message"]
  }
  "run.outcome": {
    outcome: Arg["choice"]
  }
  "run.players": {
    moved: Arg["number"]
    from: Arg["text"]
    to: Arg["text"]
    returned: Arg["number"]
  }
  "run.reason": {
    reason: Arg["choice"]
  }
  "run.refusal": {
    answer: Arg["text"]
  }
  "run.removed": {
    artefact: Arg["text"]
    version: Arg["text"]
  }
  "run.room": {
    needed: Arg["message"]
    free: Arg["message"]
  }
  "run.status": {
    status: Arg["choice"]
  }
  "run.step-kind": {
    kind: Arg["choice"]
  }
  "run.step-on": {
    kind: Arg["choice"]
    step: Arg["message"]
    service: Arg["text"]
  }
  "run.title": {
    kind: Arg["choice"]
    stage: Arg["choice"]
  }
  "run.unchanged": {
    artefact: Arg["text"]
    version: Arg["text"]
  }
  "run.version": {
    artefact: Arg["text"]
    version: Arg["text"]
  }
  "steward.account.devices-summary": {
    count: Arg["number"]
  }
  "steward.account.identity": Record<string, never>
  "steward.account.manage-notifications": Record<string, never>
  "steward.account.notifications": Record<string, never>
  "steward.account.open": Record<string, never>
  "steward.account.security": Record<string, never>
  "steward.announcements.ask": Record<string, never>
  "steward.announcements.base-template": Record<string, never>
  "steward.announcements.base-template-note": Record<string, never>
  "steward.announcements.blocker": {
    error: Arg["choice"]
    channel: Arg["text"]
  }
  "steward.announcements.cancel-sending": Record<string, never>
  "steward.announcements.cancel-sending-ask": Record<string, never>
  "steward.announcements.changed": {
    time: Arg["text"]
  }
  "steward.announcements.channel": {
    language: Arg["text"]
  }
  "steward.announcements.channels": Record<string, never>
  "steward.announcements.compose": Record<string, never>
  "steward.announcements.compose-unavailable": Record<string, never>
  "steward.announcements.conflict": Record<string, never>
  "steward.announcements.conflict-keep": Record<string, never>
  "steward.announcements.conflict-languages": {
    languages: Arg["text"]
  }
  "steward.announcements.conflict-mine": {
    title: Arg["text"]
  }
  "steward.announcements.conflict-note": Record<string, never>
  "steward.announcements.conflict-reload": Record<string, never>
  "steward.announcements.conflict-saved": {
    title: Arg["text"]
  }
  "steward.announcements.delete": Record<string, never>
  "steward.announcements.delete-template": Record<string, never>
  "steward.announcements.delete-template-ask": {
    name: Arg["text"]
  }
  "steward.announcements.deleted": Record<string, never>
  "steward.announcements.deleted-in-discord": Record<string, never>
  "steward.announcements.deleted-in-discord-note": Record<string, never>
  "steward.announcements.deleted-in-discord-update-blocked": Record<string, never>
  "steward.announcements.delivery-error": {
    error: Arg["choice"]
  }
  "steward.announcements.delivery-frozen": Record<string, never>
  "steward.announcements.delivery-source-changed": Record<string, never>
  "steward.announcements.discord-edited-at": {
    time: Arg["text"]
  }
  "steward.announcements.draft": Record<string, never>
  "steward.announcements.drafts": Record<string, never>
  "steward.announcements.duplicate": Record<string, never>
  "steward.announcements.duplicated": Record<string, never>
  "steward.announcements.edit-receipts-heading": Record<string, never>
  "steward.announcements.edit-revision": {
    revision: Arg["number"]
  }
  "steward.announcements.edit-sent": Record<string, never>
  "steward.announcements.edit-state": {
    state: Arg["choice"]
  }
  "steward.announcements.edit-unavailable": Record<string, never>
  "steward.announcements.edited-at": {
    time: Arg["text"]
  }
  "steward.announcements.editing": {
    languages: Arg["text"]
  }
  "steward.announcements.editor-unavailable": Record<string, never>
  "steward.announcements.editor-unavailable-detail": Record<string, never>
  "steward.announcements.empty": Record<string, never>
  "steward.announcements.inspect-discord": Record<string, never>
  "steward.announcements.inspect-requested": Record<string, never>
  "steward.announcements.keep-waiting": Record<string, never>
  "steward.announcements.latest-approved": {
    revision: Arg["number"]
  }
  "steward.announcements.no-channel": Record<string, never>
  "steward.announcements.no-drafts": Record<string, never>
  "steward.announcements.no-match": Record<string, never>
  "steward.announcements.no-templates": Record<string, never>
  "steward.announcements.none-open": Record<string, never>
  "steward.announcements.not-everywhere": {
    count: Arg["number"]
  }
  "steward.announcements.not-posted": {
    language: Arg["text"]
  }
  "steward.announcements.observed-at": {
    time: Arg["text"]
  }
  "steward.announcements.observed-differs": Record<string, never>
  "steward.announcements.observed-revision": {
    revision: Arg["number"]
  }
  "steward.announcements.observed-uncertain": Record<string, never>
  "steward.announcements.observed-uncertain-at": {
    time: Arg["text"]
  }
  "steward.announcements.observed-unknown-revision": Record<string, never>
  "steward.announcements.open-in-discord": Record<string, never>
  "steward.announcements.open-in-discord-language": {
    language: Arg["text"]
  }
  "steward.announcements.open-receipt": Record<string, never>
  "steward.announcements.post-state": {
    state: Arg["choice"]
  }
  "steward.announcements.posted": {
    language: Arg["text"]
  }
  "steward.announcements.posted-source-changed": Record<string, never>
  "steward.announcements.posting": {
    language: Arg["text"]
  }
  "steward.announcements.preview-approved": Record<string, never>
  "steward.announcements.preview-observed": Record<string, never>
  "steward.announcements.preview-posted": Record<string, never>
  "steward.announcements.preview-source": Record<string, never>
  "steward.announcements.receipts-heading": Record<string, never>
  "steward.announcements.remove-ask": Record<string, never>
  "steward.announcements.remove-consequence": {
    consequence: Arg["choice"]
    language: Arg["text"]
    channel: Arg["text"]
  }
  "steward.announcements.remove-consequences-changed": Record<string, never>
  "steward.announcements.remove-scheduled": {
    time: Arg["text"]
  }
  "steward.announcements.removed-at": {
    time: Arg["text"]
  }
  "steward.announcements.removed-badge": Record<string, never>
  "steward.announcements.reschedule": Record<string, never>
  "steward.announcements.retry": {
    languages: Arg["text"]
  }
  "steward.announcements.save-template": Record<string, never>
  "steward.announcements.saved": Record<string, never>
  "steward.announcements.schedule": Record<string, never>
  "steward.announcements.schedule-cleared": Record<string, never>
  "steward.announcements.schedule-set": Record<string, never>
  "steward.announcements.schedule-title": Record<string, never>
  "steward.announcements.scheduled-at": {
    time: Arg["text"]
  }
  "steward.announcements.scheduled-channels": Record<string, never>
  "steward.announcements.search": Record<string, never>
  "steward.announcements.send": Record<string, never>
  "steward.announcements.send-short": Record<string, never>
  "steward.announcements.sending": Record<string, never>
  "steward.announcements.sending-cancelled": Record<string, never>
  "steward.announcements.sending-paused": Record<string, never>
  "steward.announcements.sent": Record<string, never>
  "steward.announcements.sent-at": {
    time: Arg["text"]
  }
  "steward.announcements.tab": Record<string, never>
  "steward.announcements.template": Record<string, never>
  "steward.announcements.template-deleted": Record<string, never>
  "steward.announcements.template-name": Record<string, never>
  "steward.announcements.template-saved": Record<string, never>
  "steward.announcements.templates": Record<string, never>
  "steward.announcements.test-edited-since": {
    language: Arg["text"]
  }
  "steward.announcements.test-sent-approved": {
    approval: Arg["number"]
  }
  "steward.announcements.test-sent-saved": {
    time: Arg["text"]
  }
  "steward.announcements.test-sent-unsaved": Record<string, never>
  "steward.announcements.unschedule": Record<string, never>
  "steward.announcements.untitled": Record<string, never>
  "steward.announcements.update-ask": Record<string, never>
  "steward.announcements.update-discord": Record<string, never>
  "steward.announcements.update-state-changed": Record<string, never>
  "steward.announcements.update-target-id": {
    language: Arg["text"]
    channel: Arg["text"]
    messageId: Arg["text"]
  }
  "steward.announcements.update-unresolved-ack": Record<string, never>
  "steward.announcements.update-unresolved-warning": Record<string, never>
  "steward.announcements.use-template": Record<string, never>
  "steward.announcements.waiting-bot": Record<string, never>
  "steward.announcements.waiting-discord": Record<string, never>
  "steward.announcements.where": {
    channels: Arg["text"]
  }
  "steward.answer.agent-unconfigured": Record<string, never>
  "steward.answer.already-admin": Record<string, never>
  "steward.answer.announcement-consequences-changed": Record<string, never>
  "steward.answer.announcement-deleted-in-discord": Record<string, never>
  "steward.answer.announcement-delivery-started": Record<string, never>
  "steward.answer.announcement-edit-acknowledgement-required": Record<string, never>
  "steward.answer.announcement-edit-state-changed": Record<string, never>
  "steward.answer.announcement-edit-targets-changed": Record<string, never>
  "steward.answer.announcement-language": {
    language: Arg["text"]
  }
  "steward.answer.announcement-not-approved": {
    language: Arg["text"]
  }
  "steward.answer.announcement-not-editable": Record<string, never>
  "steward.answer.announcement-schedule-past": Record<string, never>
  "steward.answer.announcement-scheduled": Record<string, never>
  "steward.answer.announcement-sending": Record<string, never>
  "steward.answer.announcement-sent": Record<string, never>
  "steward.answer.answer-unreadable": Record<string, never>
  "steward.answer.artwork-refused": {
    smallest: Arg["number"]
    largest: Arg["number"]
  }
  "steward.answer.aura-range": {
    most: Arg["number"]
  }
  "steward.answer.authenticator-not-offered": Record<string, never>
  "steward.answer.authenticator-there": Record<string, never>
  "steward.answer.backup-unfinished": {
    backup: Arg["text"]
  }
  "steward.answer.block-refused": {
    output: Arg["text"]
    problem: Arg["text"]
  }
  "steward.answer.cannot-run-again": Record<string, never>
  "steward.answer.ceremony-elsewhere": {
    registration: Arg["choice"]
  }
  "steward.answer.ceremony-other-account": {
    registration: Arg["choice"]
  }
  "steward.answer.ceremony-stale": {
    registration: Arg["choice"]
  }
  "steward.answer.code-taken": Record<string, never>
  "steward.answer.code-wrong": Record<string, never>
  "steward.answer.confirm-restore": {
    replaces: Arg["text"]
  }
  "steward.answer.discord-answered": {
    status: Arg["number"]
  }
  "steward.answer.discord-unreachable": {
    error: Arg["text"]
  }
  "steward.answer.document-changed": {
    namespace: Arg["text"]
    name: Arg["text"]
  }
  "steward.answer.document-refused": {
    document: Arg["text"]
    problem: Arg["text"]
  }
  "steward.answer.draft-not-message": {
    document: Arg["text"]
  }
  "steward.answer.draft-refused": {
    document: Arg["text"]
    problem: Arg["text"]
  }
  "steward.answer.draft-undrawable": {
    document: Arg["text"]
    reason: Arg["text"]
  }
  "steward.answer.drive-unconfigured": Record<string, never>
  "steward.answer.editor-away": {
    server: Arg["text"]
  }
  "steward.answer.editor-silent": {
    server: Arg["text"]
  }
  "steward.answer.empty": Record<string, never>
  "steward.answer.enforced-already": Record<string, never>
  "steward.answer.exempt-already": Record<string, never>
  "steward.answer.grant-days": {
    most: Arg["number"]
  }
  "steward.answer.grants-per-hour": {
    count: Arg["number"]
  }
  "steward.answer.image-refused": Record<string, never>
  "steward.answer.image-too-large": {
    most: Arg["number"]
  }
  "steward.answer.interrupted": Record<string, never>
  "steward.answer.invalid-config-file": {
    format: Arg["text"]
    detail: Arg["text"]
  }
  "steward.answer.inventory-held": Record<string, never>
  "steward.answer.inventory-unlinked": Record<string, never>
  "steward.answer.key-name": {
    most: Arg["number"]
  }
  "steward.answer.key-not-accepted": Record<string, never>
  "steward.answer.key-not-held": Record<string, never>
  "steward.answer.key-not-recent": Record<string, never>
  "steward.answer.key-refused": {
    registration: Arg["choice"]
    why: Arg["text"]
  }
  "steward.answer.last-factor": Record<string, never>
  "steward.answer.messages-changed": {
    bundle: Arg["text"]
  }
  "steward.answer.no-access-token": Record<string, never>
  "steward.answer.no-announcement": {
    announcement: Arg["number"]
  }
  "steward.answer.no-announcement-channel": Record<string, never>
  "steward.answer.no-announcement-template": {
    template: Arg["number"]
  }
  "steward.answer.no-artwork": Record<string, never>
  "steward.answer.no-authenticator": Record<string, never>
  "steward.answer.no-backup": {
    backup: Arg["text"]
  }
  "steward.answer.no-backup-account": Record<string, never>
  "steward.answer.no-backup-series": {
    series: Arg["text"]
  }
  "steward.answer.no-bundle": {
    bundle: Arg["text"]
  }
  "steward.answer.no-code": Record<string, never>
  "steward.answer.no-document": {
    namespace: Arg["text"]
    name: Arg["text"]
  }
  "steward.answer.no-key": Record<string, never>
  "steward.answer.no-message": {
    bundle: Arg["text"]
    key: Arg["text"]
  }
  "steward.answer.no-minecraft-account": {
    player: Arg["text"]
  }
  "steward.answer.no-npc": Record<string, never>
  "steward.answer.no-pack-offer": {
    offer: Arg["text"]
  }
  "steward.answer.no-preview": {
    key: Arg["text"]
  }
  "steward.answer.no-request": {
    request: Arg["text"]
  }
  "steward.answer.no-service": {
    service: Arg["text"]
  }
  "steward.answer.no-setting": {
    group: Arg["text"]
    path: Arg["text"]
  }
  "steward.answer.no-settings": {
    service: Arg["text"]
    group: Arg["text"]
  }
  "steward.answer.no-skin": Record<string, never>
  "steward.answer.no-skin-to-copy": {
    player: Arg["text"]
  }
  "steward.answer.no-sources": Record<string, never>
  "steward.answer.no-subscription": Record<string, never>
  "steward.answer.no-such-key": Record<string, never>
  "steward.answer.not-a-member": Record<string, never>
  "steward.answer.not-admin": Record<string, never>
  "steward.answer.not-an-admin": {
    name: Arg["text"]
  }
  "steward.answer.not-below": Record<string, never>
  "steward.answer.not-in-guild": Record<string, never>
  "steward.answer.not-json": Record<string, never>
  "steward.answer.not-of-type": {
    path: Arg["text"]
    expected: Arg["choice"]
    text: Arg["text"]
  }
  "steward.answer.npc-changed": {
    name: Arg["text"]
  }
  "steward.answer.npc-dialogue-refused": {
    problem: Arg["text"]
  }
  "steward.answer.npc-item-unreadable": {
    slot: Arg["choice"]
  }
  "steward.answer.npc-name-long": {
    most: Arg["number"]
  }
  "steward.answer.npc-name-missing": Record<string, never>
  "steward.answer.npc-no-place": Record<string, never>
  "steward.answer.npc-pitch-range": Record<string, never>
  "steward.answer.npc-place-refused": Record<string, never>
  "steward.answer.override-refused": {
    key: Arg["text"]
    language: Arg["text"]
    problem: Arg["text"]
  }
  "steward.answer.pack-changed": Record<string, never>
  "steward.answer.pack-ineligible": {
    reason: Arg["choice"]
  }
  "steward.answer.pack-retry-unavailable": {
    reason: Arg["choice"]
  }
  "steward.answer.playtime-range": {
    most: Arg["duration"]
  }
  "steward.answer.preview-offline": Record<string, never>
  "steward.answer.preview-refused": {
    key: Arg["text"]
    language: Arg["text"]
    problem: Arg["text"]
  }
  "steward.answer.preview-unlinked": Record<string, never>
  "steward.answer.push-not-accepted": Record<string, never>
  "steward.answer.push-unconfigured": Record<string, never>
  "steward.answer.recovery-taken": Record<string, never>
  "steward.answer.secret-setting": {
    path: Arg["text"]
  }
  "steward.answer.self": Record<string, never>
  "steward.answer.server-silent": {
    server: Arg["text"]
  }
  "steward.answer.settings-changed": {
    service: Arg["text"]
    group: Arg["text"]
  }
  "steward.answer.settings-refused": {
    refusal: Arg["text"]
  }
  "steward.answer.settle-evidence": Record<string, never>
  "steward.answer.sign-in-elsewhere": Record<string, never>
  "steward.answer.sign-in-refused": {
    status: Arg["number"]
    uri: Arg["text"]
  }
  "steward.answer.sign-in-unconfigured": {
    missing: Arg["text"]
  }
  "steward.answer.skin-refused": Record<string, never>
  "steward.answer.skin-unavailable": {
    player: Arg["text"]
  }
  "steward.answer.spins-range": {
    most: Arg["number"]
  }
  "steward.answer.stale-runs-cursor": Record<string, never>
  "steward.answer.subscription-gone": Record<string, never>
  "steward.answer.switch-open": Record<string, never>
  "steward.answer.switch-to-active": {
    mode: Arg["choice"]
  }
  "steward.answer.take-in-offline": Record<string, never>
  "steward.answer.too-late": Record<string, never>
  "steward.answer.too-many-codes": {
    until: Arg["instant"]
  }
  "steward.answer.too-many-sign-ins": {
    wait: Arg["duration"]
  }
  "steward.answer.unknown-person": Record<string, never>
  "steward.artifact.status": {
    status: Arg["choice"]
  }
  "steward.backups.account-disconnected": Record<string, never>
  "steward.backups.account-folder": {
    folder: Arg["text"]
  }
  "steward.backups.accounts": Record<string, never>
  "steward.backups.all-partial": Record<string, never>
  "steward.backups.archive": Record<string, never>
  "steward.backups.archive-actions": {
    file: Arg["text"]
  }
  "steward.backups.archive-group-partial": Record<string, never>
  "steward.backups.archive-group-run": {
    id: Arg["number"]
  }
  "steward.backups.archive-group-uncatalogued": Record<string, never>
  "steward.backups.archive-group-uncatalogued-dated": {
    date: Arg["text"]
  }
  "steward.backups.archives": Record<string, never>
  "steward.backups.archives-summary": {
    count: Arg["number"]
    size: Arg["text"]
  }
  "steward.backups.back-up-now": Record<string, never>
  "steward.backups.backup": {
    id: Arg["text"]
  }
  "steward.backups.choose-archive": Record<string, never>
  "steward.backups.choose-target": Record<string, never>
  "steward.backups.connect": Record<string, never>
  "steward.backups.contents-filter": Record<string, never>
  "steward.backups.copied": Record<string, never>
  "steward.backups.copies": Record<string, never>
  "steward.backups.copies-unconfigured": Record<string, never>
  "steward.backups.copies-unconfigured-note": Record<string, never>
  "steward.backups.copy-failed": Record<string, never>
  "steward.backups.copy-filter": Record<string, never>
  "steward.backups.database": Record<string, never>
  "steward.backups.database-filter": Record<string, never>
  "steward.backups.database-outage": Record<string, never>
  "steward.backups.database-replaced": Record<string, never>
  "steward.backups.destination-saved": Record<string, never>
  "steward.backups.disconnect": Record<string, never>
  "steward.backups.disconnect-note": Record<string, never>
  "steward.backups.disconnect-title": {
    email: Arg["text"]
  }
  "steward.backups.disconnected": Record<string, never>
  "steward.backups.download-file": {
    file: Arg["text"]
  }
  "steward.backups.drive-unverified": Record<string, never>
  "steward.backups.drive-verified": Record<string, never>
  "steward.backups.empty-directory": Record<string, never>
  "steward.backups.google-result": {
    result: Arg["choice"]
  }
  "steward.backups.holds": {
    subject: Arg["text"]
    partial: Arg["choice"]
  }
  "steward.backups.holds-column": Record<string, never>
  "steward.backups.last-known-unavailable": Record<string, never>
  "steward.backups.latest": Record<string, never>
  "steward.backups.latest-saved-archive": Record<string, never>
  "steward.backups.left": Record<string, never>
  "steward.backups.local-only": Record<string, never>
  "steward.backups.missing": Record<string, never>
  "steward.backups.next": Record<string, never>
  "steward.backups.no-account": Record<string, never>
  "steward.backups.no-accounts": Record<string, never>
  "steward.backups.no-archive": Record<string, never>
  "steward.backups.no-archive-yet": Record<string, never>
  "steward.backups.no-archives-on-disk": Record<string, never>
  "steward.backups.no-clock": Record<string, never>
  "steward.backups.no-matching-archives": Record<string, never>
  "steward.backups.none": Record<string, never>
  "steward.backups.none-finished": Record<string, never>
  "steward.backups.not-catalogued": Record<string, never>
  "steward.backups.nothing-to-restore": Record<string, never>
  "steward.backups.offsite": Record<string, never>
  "steward.backups.offsite-state": {
    offsite: Arg["choice"]
  }
  "steward.backups.open-drive-folder": Record<string, never>
  "steward.backups.pruned": {
    rule: Arg["choice"]
  }
  "steward.backups.recovery": {
    series: Arg["choice"]
  }
  "steward.backups.recovery-note": Record<string, never>
  "steward.backups.recovery-taken": {
    series: Arg["choice"]
  }
  "steward.backups.restore": Record<string, never>
  "steward.backups.restore-target": Record<string, never>
  "steward.backups.runs": Record<string, never>
  "steward.backups.save-first": Record<string, never>
  "steward.backups.schedule-storage": Record<string, never>
  "steward.backups.series": {
    series: Arg["choice"]
  }
  "steward.backups.show-all-runs": {
    count: Arg["number"]
  }
  "steward.backups.show-fewer-runs": Record<string, never>
  "steward.backups.showing-of-archives": {
    shown: Arg["number"]
    total: Arg["number"]
  }
  "steward.backups.size": Record<string, never>
  "steward.backups.snapshot": Record<string, never>
  "steward.backups.status": Record<string, never>
  "steward.backups.status-unreadable": Record<string, never>
  "steward.backups.stop-unverified": Record<string, never>
  "steward.backups.stop-verified": Record<string, never>
  "steward.backups.storage": Record<string, never>
  "steward.backups.storage-free": {
    free: Arg["text"]
  }
  "steward.backups.storage-of": {
    used: Arg["text"]
    total: Arg["text"]
  }
  "steward.backups.storage-unreadable": Record<string, never>
  "steward.backups.title": Record<string, never>
  "steward.backups.took": Record<string, never>
  "steward.backups.type": Record<string, never>
  "steward.backups.unknown": Record<string, never>
  "steward.backups.volume-not-backed-up": Record<string, never>
  "steward.backups.volume-outage": Record<string, never>
  "steward.backups.volume-plugins": {
    service: Arg["text"]
  }
  "steward.backups.volume-replaced": Record<string, never>
  "steward.backups.written": Record<string, never>
  "steward.document-editor.accent": Record<string, never>
  "steward.document-editor.adaptations": Record<string, never>
  "steward.document-editor.adapted": {
    change: Arg["choice"]
  }
  "steward.document-editor.add": Record<string, never>
  "steward.document-editor.add-condition": Record<string, never>
  "steward.document-editor.add-image": Record<string, never>
  "steward.document-editor.add-inside-embed": Record<string, never>
  "steward.document-editor.add-line": Record<string, never>
  "steward.document-editor.add-link": Record<string, never>
  "steward.document-editor.add-text": Record<string, never>
  "steward.document-editor.add-top-level": Record<string, never>
  "steward.document-editor.beside": {
    part: Arg["choice"]
  }
  "steward.document-editor.changed": Record<string, never>
  "steward.document-editor.clear-accent": Record<string, never>
  "steward.document-editor.code": Record<string, never>
  "steward.document-editor.compare-packaged": Record<string, never>
  "steward.document-editor.components": {
    count: Arg["number"]
    most: Arg["number"]
  }
  "steward.document-editor.condition": {
    condition: Arg["choice"]
  }
  "steward.document-editor.constant": Record<string, never>
  "steward.document-editor.discard": Record<string, never>
  "steward.document-editor.dismiss": Record<string, never>
  "steward.document-editor.english-only": Record<string, never>
  "steward.document-editor.english-only-note": Record<string, never>
  "steward.document-editor.error-count": {
    count: Arg["number"]
  }
  "steward.document-editor.hide-comparison": Record<string, never>
  "steward.document-editor.image": Record<string, never>
  "steward.document-editor.keep-version": Record<string, never>
  "steward.document-editor.label": Record<string, never>
  "steward.document-editor.language": Record<string, never>
  "steward.document-editor.link": Record<string, never>
  "steward.document-editor.live": Record<string, never>
  "steward.document-editor.move-down": Record<string, never>
  "steward.document-editor.move-up": Record<string, never>
  "steward.document-editor.option": Record<string, never>
  "steward.document-editor.outdated": Record<string, never>
  "steward.document-editor.part": {
    part: Arg["choice"]
  }
  "steward.document-editor.placeholder": Record<string, never>
  "steward.document-editor.preview-paused": Record<string, never>
  "steward.document-editor.remove": Record<string, never>
  "steward.document-editor.required": Record<string, never>
  "steward.document-editor.reset-packaged": Record<string, never>
  "steward.document-editor.restore": Record<string, never>
  "steward.document-editor.restore-discard": Record<string, never>
  "steward.document-editor.save": Record<string, never>
  "steward.document-editor.saved": {
    document: Arg["text"]
  }
  "steward.document-editor.slot": {
    slot: Arg["text"]
  }
  "steward.document-editor.style": {
    style: Arg["choice"]
  }
  "steward.document-editor.upload": Record<string, never>
  "steward.document-editor.version": {
    version: Arg["choice"]
  }
  "steward.document-editor.versions": Record<string, never>
  "steward.document-editor.when": {
    of: Arg["choice"]
  }
  "steward.failure.agent-silent": Record<string, never>
  "steward.failure.docker-silent": Record<string, never>
  "steward.failure.http": {
    status: Arg["number"]
  }
  "steward.failure.loading": Record<string, never>
  "steward.failure.log-lost": Record<string, never>
  "steward.failure.not-done": Record<string, never>
  "steward.failure.not-loaded": Record<string, never>
  "steward.failure.not-requested": Record<string, never>
  "steward.failure.server-failed": {
    service: Arg["text"]
  }
  "steward.failure.server-silent": {
    service: Arg["text"]
  }
  "steward.failure.try-again": Record<string, never>
  "steward.failure.unreachable": Record<string, never>
  "steward.form.cancel": Record<string, never>
  "steward.form.changed": {
    count: Arg["number"]
  }
  "steward.form.changed-across": {
    count: Arg["number"]
    topics: Arg["text"]
  }
  "steward.form.close": Record<string, never>
  "steward.form.days": Record<string, never>
  "steward.form.discard": Record<string, never>
  "steward.form.discard-all": Record<string, never>
  "steward.form.done": Record<string, never>
  "steward.form.remove": Record<string, never>
  "steward.form.remove-named": {
    name: Arg["text"]
  }
  "steward.form.save": Record<string, never>
  "steward.form.save-all": Record<string, never>
  "steward.form.saving": Record<string, never>
  "steward.form.waiting": Record<string, never>
  "steward.form.weekday": {
    day: Arg["choice"]
  }
  "steward.game.active": Record<string, never>
  "steward.game.advancement": Record<string, never>
  "steward.game.apply-to-draft": Record<string, never>
  "steward.game.area-draft-failed": Record<string, never>
  "steward.game.area-inverted-height": {
    bottom: Arg["number"]
    top: Arg["number"]
  }
  "steward.game.area-near-edge": {
    name: Arg["text"]
    distance: Arg["number"]
    margin: Arg["number"]
  }
  "steward.game.area-numbered": {
    index: Arg["number"]
  }
  "steward.game.area-outside-map": {
    x: Arg["number"]
    z: Arg["number"]
  }
  "steward.game.area-purpose": {
    purpose: Arg["choice"]
  }
  "steward.game.area-self-intersects": Record<string, never>
  "steward.game.area-world": Record<string, never>
  "steward.game.attribute": {
    amount: Arg["text"]
    attribute: Arg["text"]
  }
  "steward.game.attribute-worn": {
    amount: Arg["text"]
    attribute: Arg["text"]
    slot: Arg["choice"]
  }
  "steward.game.aura-awarded": {
    total: Arg["number"]
  }
  "steward.game.aura-of": {
    name: Arg["text"]
  }
  "steward.game.awarded": {
    count: Arg["number"]
  }
  "steward.game.cancel-take-in": Record<string, never>
  "steward.game.cancel-take-position": Record<string, never>
  "steward.game.capture-mode": {
    mode: Arg["choice"]
  }
  "steward.game.capture-waiting": Record<string, never>
  "steward.game.close-game-draft": Record<string, never>
  "steward.game.complete": Record<string, never>
  "steward.game.complete-ask": {
    name: Arg["text"]
  }
  "steward.game.complete-note": {
    amount: Arg["number"]
    target: Arg["number"]
  }
  "steward.game.component": {
    name: Arg["text"]
    value: Arg["text"]
  }
  "steward.game.corner": {
    index: Arg["number"]
  }
  "steward.game.counting-down": Record<string, never>
  "steward.game.create-area-action": Record<string, never>
  "steward.game.custom-model-data": {
    values: Arg["text"]
  }
  "steward.game.damaged": {
    damage: Arg["number"]
  }
  "steward.game.discard-capture": Record<string, never>
  "steward.game.discard-game-draft": Record<string, never>
  "steward.game.door": Record<string, never>
  "steward.game.dyed": {
    colour: Arg["text"]
  }
  "steward.game.edit-areas": Record<string, never>
  "steward.game.edit-collection-in-game": {
    collection: Arg["text"]
  }
  "steward.game.editing-areas": Record<string, never>
  "steward.game.enchantment": {
    name: Arg["text"]
    level: Arg["text"]
  }
  "steward.game.game-draft-applied": Record<string, never>
  "steward.game.game-draft-busy": {
    mode: Arg["text"]
  }
  "steward.game.game-draft-changed": Record<string, never>
  "steward.game.game-draft-close-confirm-body": {
    world: Arg["text"]
  }
  "steward.game.game-draft-close-confirm-title": Record<string, never>
  "steward.game.game-draft-close-failed": Record<string, never>
  "steward.game.game-draft-discard-page-body": Record<string, never>
  "steward.game.game-draft-discard-page-confirm": Record<string, never>
  "steward.game.game-draft-discard-page-title": Record<string, never>
  "steward.game.game-draft-ended": Record<string, never>
  "steward.game.game-draft-height": {
    bottom: Arg["number"]
    top: Arg["number"]
  }
  "steward.game.game-draft-hotbar-full": Record<string, never>
  "steward.game.game-draft-live": Record<string, never>
  "steward.game.game-draft-locked": Record<string, never>
  "steward.game.game-draft-open-topic": {
    topic: Arg["text"]
  }
  "steward.game.game-draft-other-purpose": {
    purpose: Arg["text"]
    world: Arg["text"]
  }
  "steward.game.game-draft-other-tab": {
    world: Arg["text"]
  }
  "steward.game.game-draft-player": Record<string, never>
  "steward.game.game-draft-read-failed": Record<string, never>
  "steward.game.game-draft-retry": Record<string, never>
  "steward.game.game-draft-seed-changed": Record<string, never>
  "steward.game.game-draft-still-open": Record<string, never>
  "steward.game.game-draft-unidentified": {
    world: Arg["text"]
  }
  "steward.game.game-draft-unloaded-world": {
    world: Arg["text"]
  }
  "steward.game.game-draft-wrong-world": {
    playerWorld: Arg["text"]
    world: Arg["text"]
  }
  "steward.game.game-draft-wrong-world-existing": {
    playerWorld: Arg["text"]
    world: Arg["text"]
  }
  "steward.game.item": Record<string, never>
  "steward.game.item-data-changed": {
    name: Arg["text"]
  }
  "steward.game.item-model": {
    model: Arg["text"]
  }
  "steward.game.kit": Record<string, never>
  "steward.game.kit-numbered": {
    index: Arg["number"]
  }
  "steward.game.kits-full": {
    most: Arg["number"]
  }
  "steward.game.label-placeholder": Record<string, never>
  "steward.game.loadout-line": {
    amount: Arg["number"]
    name: Arg["text"]
  }
  "steward.game.locked": Record<string, never>
  "steward.game.milestones-add-milestone": Record<string, never>
  "steward.game.milestones-add-objective": Record<string, never>
  "steward.game.milestones-border-region-in-use": {
    region: Arg["text"]
  }
  "steward.game.milestones-close-inspector": Record<string, never>
  "steward.game.milestones-completed": Record<string, never>
  "steward.game.milestones-completed-editable-note": Record<string, never>
  "steward.game.milestones-configured-totals": Record<string, never>
  "steward.game.milestones-consecutive-empty": Record<string, never>
  "steward.game.milestones-key-immutable": Record<string, never>
  "steward.game.milestones-legacy-name-note": Record<string, never>
  "steward.game.milestones-live-retry": Record<string, never>
  "steward.game.milestones-live-unavailable": Record<string, never>
  "steward.game.milestones-name-de": Record<string, never>
  "steward.game.milestones-name-en": Record<string, never>
  "steward.game.milestones-no-objectives": Record<string, never>
  "steward.game.milestones-objective-progress": {
    amount: Arg["number"]
    target: Arg["number"]
  }
  "steward.game.milestones-open-translations": Record<string, never>
  "steward.game.milestones-open-type-frozen": Record<string, never>
  "steward.game.milestones-participation-gate-missing": Record<string, never>
  "steward.game.milestones-participation-gate-multiple": Record<string, never>
  "steward.game.milestones-pending-reload": Record<string, never>
  "steward.game.milestones-read-only-notice": Record<string, never>
  "steward.game.milestones-reload-refused": Record<string, never>
  "steward.game.milestones-remove-live-unread-reason": Record<string, never>
  "steward.game.milestones-remove-stored-reason": Record<string, never>
  "steward.game.milestones-subjects-blocks": Record<string, never>
  "steward.game.milestones-subjects-entities": Record<string, never>
  "steward.game.milestones-subjects-items": Record<string, never>
  "steward.game.milestones-technical-key": Record<string, never>
  "steward.game.milestones-technical-key-auto": Record<string, never>
  "steward.game.milestones-track-list": Record<string, never>
  "steward.game.milestones-unlocked-order": Record<string, never>
  "steward.game.milestones-unmatched-note": Record<string, never>
  "steward.game.milestones-unmatched-section": Record<string, never>
  "steward.game.more-enchantments": {
    count: Arg["number"]
  }
  "steward.game.move-down": {
    name: Arg["text"]
  }
  "steward.game.move-up": {
    name: Arg["text"]
  }
  "steward.game.new-area-in-game": Record<string, never>
  "steward.game.new-collection-area-in-game": {
    collection: Arg["text"]
  }
  "steward.game.new-polygon": Record<string, never>
  "steward.game.no-areas-in-world": Record<string, never>
  "steward.game.no-awards": Record<string, never>
  "steward.game.no-kits": Record<string, never>
  "steward.game.no-loadout": Record<string, never>
  "steward.game.no-round": Record<string, never>
  "steward.game.no-spawn-exceptions": Record<string, never>
  "steward.game.no-way-back": Record<string, never>
  "steward.game.pack": Record<string, never>
  "steward.game.pack-active": {
    size: Arg["text"]
    at: Arg["text"]
  }
  "steward.game.pack-again": Record<string, never>
  "steward.game.pack-again-failed": Record<string, never>
  "steward.game.pack-again-sent": Record<string, never>
  "steward.game.pack-block-reason": {
    reason: Arg["choice"]
  }
  "steward.game.pack-building": {
    at: Arg["text"]
  }
  "steward.game.pack-built-at": {
    at: Arg["text"]
  }
  "steward.game.pack-failed": {
    reason: Arg["text"]
  }
  "steward.game.pack-input-error": {
    reason: Arg["text"]
  }
  "steward.game.pack-map": Record<string, never>
  "steward.game.pack-none": Record<string, never>
  "steward.game.pack-offer-audience-unknown": Record<string, never>
  "steward.game.pack-offer-counts": {
    loaded: Arg["number"]
    sent: Arg["number"]
    failed: Arg["number"]
    unresolved: Arg["number"]
  }
  "steward.game.pack-offer-paused-players": {
    count: Arg["number"]
  }
  "steward.game.pack-offer-resolve": Record<string, never>
  "steward.game.pack-offer-resolve-ask": Record<string, never>
  "steward.game.pack-offer-resolve-failed": Record<string, never>
  "steward.game.pack-offer-resolve-note": Record<string, never>
  "steward.game.pack-offer-resolved": Record<string, never>
  "steward.game.pack-offer-unresolved": Record<string, never>
  "steward.game.pack-offer-zero-proved": Record<string, never>
  "steward.game.pack-published": Record<string, never>
  "steward.game.pack-shortcut": Record<string, never>
  "steward.game.pack-swap": Record<string, never>
  "steward.game.pack-swap-ask": Record<string, never>
  "steward.game.pack-swap-changed": Record<string, never>
  "steward.game.pack-swap-countdown": {
    duration: Arg["text"]
  }
  "steward.game.pack-swap-hold": Record<string, never>
  "steward.game.pack-swap-lost": {
    reason: Arg["text"]
  }
  "steward.game.pack-swap-map": Record<string, never>
  "steward.game.pack-swap-note": Record<string, never>
  "steward.game.polygon-name": Record<string, never>
  "steward.game.reason": Record<string, never>
  "steward.game.reason-placeholder": Record<string, never>
  "steward.game.registered": {
    count: Arg["number"]
  }
  "steward.game.remove-ask": {
    name: Arg["text"]
  }
  "steward.game.remove-it": Record<string, never>
  "steward.game.reset-ask": Record<string, never>
  "steward.game.reset-note": Record<string, never>
  "steward.game.reset-pending": Record<string, never>
  "steward.game.reset-track": Record<string, never>
  "steward.game.round": Record<string, never>
  "steward.game.running": Record<string, never>
  "steward.game.select-spawn-exceptions": Record<string, never>
  "steward.game.selecting-spawn-exceptions": Record<string, never>
  "steward.game.side-both": Record<string, never>
  "steward.game.side-bottom": Record<string, never>
  "steward.game.side-east": Record<string, never>
  "steward.game.side-none": Record<string, never>
  "steward.game.side-north": Record<string, never>
  "steward.game.side-south": Record<string, never>
  "steward.game.side-top": Record<string, never>
  "steward.game.side-west": Record<string, never>
  "steward.game.spawn-exceptions-areas-changed": Record<string, never>
  "steward.game.spawn-exceptions-capture-failed": Record<string, never>
  "steward.game.spawn-exceptions-capture-timeout": Record<string, never>
  "steward.game.spawn-exceptions-locked": Record<string, never>
  "steward.game.spawn-exceptions-not-applied": Record<string, never>
  "steward.game.spawn-exceptions-reload-failed": Record<string, never>
  "steward.game.spawn-exceptions-save-areas-first": Record<string, never>
  "steward.game.spins-awarded": {
    total: Arg["number"]
  }
  "steward.game.spins-of": {
    name: Arg["text"]
  }
  "steward.game.start": {
    anyway: Arg["choice"]
  }
  "steward.game.start-ask": {
    anyway: Arg["choice"]
  }
  "steward.game.start-round": Record<string, never>
  "steward.game.starting-capture": Record<string, never>
  "steward.game.take-block": Record<string, never>
  "steward.game.take-corner": {
    index: Arg["number"]
  }
  "steward.game.take-in": Record<string, never>
  "steward.game.take-in-failed": Record<string, never>
  "steward.game.take-position": Record<string, never>
  "steward.game.take-position-failed": Record<string, never>
  "steward.game.trapdoor": Record<string, never>
  "steward.game.unbreakable": Record<string, never>
  "steward.game.unlock": Record<string, never>
  "steward.game.unlock-ask": {
    name: Arg["text"]
  }
  "steward.game.unlocked": {
    at: Arg["text"]
  }
  "steward.identity.copy": {
    what: Arg["text"]
  }
  "steward.identity.discord-id": Record<string, never>
  "steward.identity.host": Record<string, never>
  "steward.identity.minecraft-uuid": Record<string, never>
  "steward.identity.never-joined": Record<string, never>
  "steward.identity.no-avatar": Record<string, never>
  "steward.identity.no-discord": Record<string, never>
  "steward.identity.no-discord-name": Record<string, never>
  "steward.identity.no-head": Record<string, never>
  "steward.identity.no-minecraft": Record<string, never>
  "steward.identity.no-minecraft-name": Record<string, never>
  "steward.identity.no-name": Record<string, never>
  "steward.identity.open-person": Record<string, never>
  "steward.image.drift": {
    drift: Arg["choice"]
  }
  "steward.image.label": Record<string, never>
  "steward.image.local-jars": Record<string, never>
  "steward.image.unchecked-tip": Record<string, never>
  "steward.journal.actor-by": Record<string, never>
  "steward.journal.after-hours": {
    hours: Arg["number"]
    minutes: Arg["number"]
  }
  "steward.journal.after-minutes": {
    minutes: Arg["number"]
  }
  "steward.journal.all-clear": Record<string, never>
  "steward.journal.checked": {
    when: Arg["text"]
  }
  "steward.journal.days": {
    days: Arg["number"]
  }
  "steward.journal.kind": {
    kind: Arg["choice"]
  }
  "steward.journal.kind-filter": Record<string, never>
  "steward.journal.meter": {
    subject: Arg["text"]
    value: Arg["number"]
    limit: Arg["number"]
  }
  "steward.journal.no-earlier-entry": Record<string, never>
  "steward.journal.no-entry": Record<string, never>
  "steward.journal.nothing-open": Record<string, never>
  "steward.journal.older": Record<string, never>
  "steward.journal.open-now": Record<string, never>
  "steward.journal.open-target": {
    target: Arg["text"]
  }
  "steward.journal.quoted": {
    word: Arg["text"]
  }
  "steward.journal.read-as": Record<string, never>
  "steward.journal.search": Record<string, never>
  "steward.journal.search-hint": Record<string, never>
  "steward.journal.stream": Record<string, never>
  "steward.journal.title": Record<string, never>
  "steward.journal.today": Record<string, never>
  "steward.journal.unreadable": Record<string, never>
  "steward.journal.window": {
    window: Arg["choice"]
  }
  "steward.journal.window-filter": Record<string, never>
  "steward.journal.yesterday": Record<string, never>
  "steward.keys.aborted": Record<string, never>
  "steward.keys.add": Record<string, never>
  "steward.keys.add-app": Record<string, never>
  "steward.keys.add-note": {
    domain: Arg["text"]
  }
  "steward.keys.add-title": Record<string, never>
  "steward.keys.already-registered": Record<string, never>
  "steward.keys.another-first": Record<string, never>
  "steward.keys.app-heading": Record<string, never>
  "steward.keys.app-instead": Record<string, never>
  "steward.keys.app-qr": Record<string, never>
  "steward.keys.app-scan": Record<string, never>
  "steward.keys.app-secret": Record<string, never>
  "steward.keys.app-title": Record<string, never>
  "steward.keys.back-to-overview": Record<string, never>
  "steward.keys.brand": Record<string, never>
  "steward.keys.browser-cannot": Record<string, never>
  "steward.keys.call-it": Record<string, never>
  "steward.keys.call-this-one": Record<string, never>
  "steward.keys.cancelled": Record<string, never>
  "steward.keys.checking": Record<string, never>
  "steward.keys.closed": Record<string, never>
  "steward.keys.code-label": Record<string, never>
  "steward.keys.confirm-code": Record<string, never>
  "steward.keys.did-not-work": Record<string, never>
  "steward.keys.either-factor-title": Record<string, never>
  "steward.keys.end-step-up": Record<string, never>
  "steward.keys.heading": Record<string, never>
  "steward.keys.hold-for": {
    length: Arg["duration"]
  }
  "steward.keys.hold-key": Record<string, never>
  "steward.keys.hold-title": Record<string, never>
  "steward.keys.keep-it": Record<string, never>
  "steward.keys.last-used": {
    at: Arg["instant"]
  }
  "steward.keys.longer-hold": Record<string, never>
  "steward.keys.my-iphone": Record<string, never>
  "steward.keys.my-key": Record<string, never>
  "steward.keys.my-mac": Record<string, never>
  "steward.keys.my-phone": Record<string, never>
  "steward.keys.new-name": {
    key: Arg["text"]
  }
  "steward.keys.no-answer": Record<string, never>
  "steward.keys.no-app": Record<string, never>
  "steward.keys.no-key": Record<string, never>
  "steward.keys.no-key-returned": Record<string, never>
  "steward.keys.no-keys-here": Record<string, never>
  "steward.keys.no-keys-note": Record<string, never>
  "steward.keys.nobody-can-sign-in": Record<string, never>
  "steward.keys.not-accepted": Record<string, never>
  "steward.keys.not-backed-up": Record<string, never>
  "steward.keys.not-found": Record<string, never>
  "steward.keys.not-held": Record<string, never>
  "steward.keys.not-now": Record<string, never>
  "steward.keys.not-registered": Record<string, never>
  "steward.keys.not-set": {
    setting: Arg["text"]
  }
  "steward.keys.only-factor": Record<string, never>
  "steward.keys.open-directly": Record<string, never>
  "steward.keys.open-in-app": Record<string, never>
  "steward.keys.or": Record<string, never>
  "steward.keys.register": Record<string, never>
  "steward.keys.register-this": Record<string, never>
  "steward.keys.registered": {
    at: Arg["instant"]
  }
  "steward.keys.registration-incomplete": Record<string, never>
  "steward.keys.remove": {
    key: Arg["text"]
  }
  "steward.keys.remove-app": Record<string, never>
  "steward.keys.remove-app-note": Record<string, never>
  "steward.keys.remove-app-title": Record<string, never>
  "steward.keys.remove-it": Record<string, never>
  "steward.keys.remove-note": Record<string, never>
  "steward.keys.remove-title": {
    key: Arg["text"]
  }
  "steward.keys.rename": {
    key: Arg["text"]
  }
  "steward.keys.rename-title": Record<string, never>
  "steward.keys.season": Record<string, never>
  "steward.keys.second-key": Record<string, never>
  "steward.keys.setup-title": Record<string, never>
  "steward.keys.sign-in": Record<string, never>
  "steward.keys.sign-in-incomplete": Record<string, never>
  "steward.keys.sign-out-instead": Record<string, never>
  "steward.keys.signed-in-as": {
    name: Arg["text"]
  }
  "steward.keys.step-up-holds": {
    until: Arg["instant"]
  }
  "steward.keys.step-up-lasts": {
    length: Arg["duration"]
  }
  "steward.keys.step-up-title": Record<string, never>
  "steward.keys.try-again": Record<string, never>
  "steward.keys.unexplained": Record<string, never>
  "steward.keys.unsupported": Record<string, never>
  "steward.keys.use-code": Record<string, never>
  "steward.keys.use-key": Record<string, never>
  "steward.keys.waiting": Record<string, never>
  "steward.keys.with-discord": Record<string, never>
  "steward.keys.wrong-domain": Record<string, never>
  "steward.location.apply": Record<string, never>
  "steward.location.capture-dropped": Record<string, never>
  "steward.location.capture-other-world": {
    world: Arg["text"]
    pinned: Arg["text"]
  }
  "steward.location.captured": Record<string, never>
  "steward.location.edit": Record<string, never>
  "steward.location.edit-named": {
    name: Arg["text"]
  }
  "steward.location.height-warning": {
    world: Arg["text"]
    min: Arg["number"]
    max: Arg["number"]
  }
  "steward.location.number": Record<string, never>
  "steward.location.pinned": Record<string, never>
  "steward.location.pinned-remove": Record<string, never>
  "steward.location.pitch": Record<string, never>
  "steward.location.range": {
    least: Arg["number"]
    most: Arg["number"]
  }
  "steward.location.revert-field": {
    field: Arg["text"]
    value: Arg["text"]
  }
  "steward.location.revert-named": {
    name: Arg["text"]
  }
  "steward.location.unset": Record<string, never>
  "steward.location.whole": Record<string, never>
  "steward.location.world": Record<string, never>
  "steward.location.world-required": Record<string, never>
  "steward.location.x": Record<string, never>
  "steward.location.y": Record<string, never>
  "steward.location.yaw": Record<string, never>
  "steward.location.z": Record<string, never>
  "steward.message-editor.action": Record<string, never>
  "steward.message-editor.add-case": Record<string, never>
  "steward.message-editor.add-colour": Record<string, never>
  "steward.message-editor.add-variant": Record<string, never>
  "steward.message-editor.apply": Record<string, never>
  "steward.message-editor.as-it-looks": Record<string, never>
  "steward.message-editor.back": Record<string, never>
  "steward.message-editor.bold": Record<string, never>
  "steward.message-editor.by-number": Record<string, never>
  "steward.message-editor.by-value": Record<string, never>
  "steward.message-editor.capital-first": Record<string, never>
  "steward.message-editor.clear-formatting": Record<string, never>
  "steward.message-editor.click": Record<string, never>
  "steward.message-editor.click-value": Record<string, never>
  "steward.message-editor.code": Record<string, never>
  "steward.message-editor.colour": Record<string, never>
  "steward.message-editor.configure-block": Record<string, never>
  "steward.message-editor.copy-to-clipboard": Record<string, never>
  "steward.message-editor.custom-value": Record<string, never>
  "steward.message-editor.default-style": Record<string, never>
  "steward.message-editor.empty": Record<string, never>
  "steward.message-editor.exact-number": Record<string, never>
  "steward.message-editor.fallen-back": Record<string, never>
  "steward.message-editor.glyph": Record<string, never>
  "steward.message-editor.gradient": Record<string, never>
  "steward.message-editor.hex-colour": Record<string, never>
  "steward.message-editor.hover": Record<string, never>
  "steward.message-editor.insert": Record<string, never>
  "steward.message-editor.insert-block": Record<string, never>
  "steward.message-editor.italic": Record<string, never>
  "steward.message-editor.line-break": Record<string, never>
  "steward.message-editor.link": Record<string, never>
  "steward.message-editor.member": Record<string, never>
  "steward.message-editor.new-case": Record<string, never>
  "steward.message-editor.no-colour": Record<string, never>
  "steward.message-editor.no-matches": Record<string, never>
  "steward.message-editor.obfuscated": Record<string, never>
  "steward.message-editor.open-url": Record<string, never>
  "steward.message-editor.override": Record<string, never>
  "steward.message-editor.packaged-now": Record<string, never>
  "steward.message-editor.packaged-then": Record<string, never>
  "steward.message-editor.place": {
    place: Arg["choice"]
  }
  "steward.message-editor.placed": Record<string, never>
  "steward.message-editor.placeholder": Record<string, never>
  "steward.message-editor.remove": Record<string, never>
  "steward.message-editor.remove-case": Record<string, never>
  "steward.message-editor.remove-colour": Record<string, never>
  "steward.message-editor.remove-variant": Record<string, never>
  "steward.message-editor.run-command": Record<string, never>
  "steward.message-editor.search-insert": Record<string, never>
  "steward.message-editor.section-blocks": Record<string, never>
  "steward.message-editor.section-globals": Record<string, never>
  "steward.message-editor.section-local": Record<string, never>
  "steward.message-editor.section-slots": Record<string, never>
  "steward.message-editor.send-in-discord": Record<string, never>
  "steward.message-editor.show-in-game": Record<string, never>
  "steward.message-editor.source": Record<string, never>
  "steward.message-editor.strikethrough": Record<string, never>
  "steward.message-editor.suggest-command": Record<string, never>
  "steward.message-editor.take-over": Record<string, never>
  "steward.message-editor.the-number": Record<string, never>
  "steward.message-editor.tone": Record<string, never>
  "steward.message-editor.underlined": Record<string, never>
  "steward.message-editor.unused": Record<string, never>
  "steward.message-editor.variant": Record<string, never>
  "steward.network.more": {
    count: Arg["number"]
  }
  "steward.network.no-name": Record<string, never>
  "steward.network.no-roster": Record<string, never>
  "steward.network.no-service": Record<string, never>
  "steward.network.players": Record<string, never>
  "steward.network.players-online": {
    count: Arg["number"]
  }
  "steward.notifications.added": {
    at: Arg["instant"]
  }
  "steward.notifications.by-channel": {
    type: Arg["text"]
    channel: Arg["text"]
  }
  "steward.notifications.devices": Record<string, never>
  "steward.notifications.discord": Record<string, never>
  "steward.notifications.last-notified": {
    at: Arg["instant"]
  }
  "steward.notifications.no-device": Record<string, never>
  "steward.notifications.no-push": Record<string, never>
  "steward.notifications.not-configured": Record<string, never>
  "steward.notifications.notify-about": Record<string, never>
  "steward.notifications.off": Record<string, never>
  "steward.notifications.on": Record<string, never>
  "steward.notifications.open-thresholds": Record<string, never>
  "steward.notifications.push": Record<string, never>
  "steward.notifications.remove-device": {
    name: Arg["text"]
  }
  "steward.notifications.sample": {
    type: Arg["choice"]
  }
  "steward.notifications.send-test": {
    name: Arg["text"]
  }
  "steward.notifications.test-notifications": Record<string, never>
  "steward.notifications.this-device": Record<string, never>
  "steward.notifications.this-one": Record<string, never>
  "steward.notifications.title": Record<string, never>
  "steward.notifications.turn-off": Record<string, never>
  "steward.notifications.turn-on": Record<string, never>
  "steward.notifications.type": {
    type: Arg["choice"]
  }
  "steward.notifications.unnamed": Record<string, never>
  "steward.npcs.actions-of": {
    name: Arg["text"]
  }
  "steward.npcs.add-answer": Record<string, never>
  "steward.npcs.add-linked-step": Record<string, never>
  "steward.npcs.add-page": Record<string, never>
  "steward.npcs.add-step": Record<string, never>
  "steward.npcs.answer-count": {
    count: Arg["number"]
    most: Arg["number"]
  }
  "steward.npcs.answer-number": {
    index: Arg["number"]
  }
  "steward.npcs.answer-text": {
    index: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.answer-then": {
    index: Arg["number"]
  }
  "steward.npcs.answers": Record<string, never>
  "steward.npcs.arrange": Record<string, never>
  "steward.npcs.arranged": Record<string, never>
  "steward.npcs.back": Record<string, never>
  "steward.npcs.browser-preview": Record<string, never>
  "steward.npcs.cancel-play": Record<string, never>
  "steward.npcs.canvas-language": Record<string, never>
  "steward.npcs.changed": Record<string, never>
  "steward.npcs.conflict": {
    name: Arg["text"]
  }
  "steward.npcs.conflict-note": {
    live: Arg["number"]
    read: Arg["number"]
  }
  "steward.npcs.copy-from": Record<string, never>
  "steward.npcs.copy-skin": Record<string, never>
  "steward.npcs.create": Record<string, never>
  "steward.npcs.cut-width": Record<string, never>
  "steward.npcs.default-skin": Record<string, never>
  "steward.npcs.delete": Record<string, never>
  "steward.npcs.delete-ask": {
    name: Arg["text"]
  }
  "steward.npcs.delete-note": Record<string, never>
  "steward.npcs.delete-step": Record<string, never>
  "steward.npcs.deleted": {
    name: Arg["text"]
  }
  "steward.npcs.dialogue-defaults": Record<string, never>
  "steward.npcs.dialogue-settings": Record<string, never>
  "steward.npcs.discard": Record<string, never>
  "steward.npcs.discard-ask": {
    name: Arg["text"]
  }
  "steward.npcs.discard-note": {
    version: Arg["number"]
  }
  "steward.npcs.draft-unpublished": Record<string, never>
  "steward.npcs.drag-start": Record<string, never>
  "steward.npcs.duplicate": Record<string, never>
  "steward.npcs.duplicated-draft": {
    name: Arg["text"]
  }
  "steward.npcs.edge-label": {
    from: Arg["number"]
    to: Arg["number"]
  }
  "steward.npcs.edit": Record<string, never>
  "steward.npcs.empty-slot": Record<string, never>
  "steward.npcs.end": Record<string, never>
  "steward.npcs.fit": Record<string, never>
  "steward.npcs.graph": Record<string, never>
  "steward.npcs.is-live": Record<string, never>
  "steward.npcs.items": Record<string, never>
  "steward.npcs.language": {
    language: Arg["choice"]
  }
  "steward.npcs.leads-to": Record<string, never>
  "steward.npcs.lines": {
    lines: Arg["number"]
    limit: Arg["number"]
  }
  "steward.npcs.link-removed": Record<string, never>
  "steward.npcs.live": {
    version: Arg["number"]
  }
  "steward.npcs.load": Record<string, never>
  "steward.npcs.load-live": {
    live: Arg["number"]
  }
  "steward.npcs.loaded": {
    number: Arg["number"]
  }
  "steward.npcs.loaded-undo": Record<string, never>
  "steward.npcs.missing-count": {
    count: Arg["number"]
  }
  "steward.npcs.move-answer-down": {
    index: Arg["number"]
  }
  "steward.npcs.move-answer-up": {
    index: Arg["number"]
  }
  "steward.npcs.move-page-down": {
    index: Arg["number"]
  }
  "steward.npcs.move-page-up": {
    index: Arg["number"]
  }
  "steward.npcs.name": Record<string, never>
  "steward.npcs.name-in": {
    language: Arg["choice"]
  }
  "steward.npcs.next-page": Record<string, never>
  "steward.npcs.no-german-name": Record<string, never>
  "steward.npcs.no-icon": Record<string, never>
  "steward.npcs.no-match": Record<string, never>
  "steward.npcs.no-text": Record<string, never>
  "steward.npcs.node-hint": Record<string, never>
  "steward.npcs.none": Record<string, never>
  "steward.npcs.not-played": Record<string, never>
  "steward.npcs.not-published": Record<string, never>
  "steward.npcs.not-published-yet": Record<string, never>
  "steward.npcs.overwrite": {
    live: Arg["number"]
  }
  "steward.npcs.own-portrait": Record<string, never>
  "steward.npcs.page": {
    number: Arg["number"]
  }
  "steward.npcs.page-count": {
    count: Arg["number"]
  }
  "steward.npcs.page-of": {
    current: Arg["number"]
    total: Arg["number"]
  }
  "steward.npcs.pick-item": Record<string, never>
  "steward.npcs.pitch": Record<string, never>
  "steward.npcs.place": Record<string, never>
  "steward.npcs.plate": Record<string, never>
  "steward.npcs.plate-colour": Record<string, never>
  "steward.npcs.plate-colour-of": {
    colour: Arg["choice"]
  }
  "steward.npcs.plate-icon": Record<string, never>
  "steward.npcs.plate-icon-of": {
    icon: Arg["choice"]
  }
  "steward.npcs.plate-note": Record<string, never>
  "steward.npcs.play": Record<string, never>
  "steward.npcs.playthrough-keys": Record<string, never>
  "steward.npcs.portrait": Record<string, never>
  "steward.npcs.portrait-not-saved": Record<string, never>
  "steward.npcs.portrait-pending": Record<string, never>
  "steward.npcs.portrait-size": {
    width: Arg["number"]
    height: Arg["number"]
    smallest: Arg["number"]
    largest: Arg["number"]
  }
  "steward.npcs.portrait-too-big": Record<string, never>
  "steward.npcs.pose": Record<string, never>
  "steward.npcs.pose-of": {
    pose: Arg["choice"]
  }
  "steward.npcs.preview": Record<string, never>
  "steward.npcs.preview-continue": Record<string, never>
  "steward.npcs.preview-missing-step": Record<string, never>
  "steward.npcs.preview-restart": Record<string, never>
  "steward.npcs.previous-page": Record<string, never>
  "steward.npcs.problem-answer-menu-unknown": {
    number: Arg["number"]
    index: Arg["number"]
    menu: Arg["text"]
  }
  "steward.npcs.problem-answer-text": {
    number: Arg["number"]
    index: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.problem-menu-unknown": {
    number: Arg["number"]
    menu: Arg["text"]
  }
  "steward.npcs.problem-name": {
    language: Arg["choice"]
  }
  "steward.npcs.problem-place": Record<string, never>
  "steward.npcs.problem-step-page-tall": {
    number: Arg["number"]
    page: Arg["number"]
    language: Arg["choice"]
    limit: Arg["number"]
  }
  "steward.npcs.problem-step-page-text": {
    number: Arg["number"]
    page: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.problem-step-tall": {
    number: Arg["number"]
    language: Arg["choice"]
    limit: Arg["number"]
  }
  "steward.npcs.problem-step-text": {
    number: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.problems": {
    count: Arg["number"]
  }
  "steward.npcs.problems-and-warnings": {
    problems: Arg["number"]
    warnings: Arg["number"]
  }
  "steward.npcs.problems-heading": Record<string, never>
  "steward.npcs.publish": Record<string, never>
  "steward.npcs.publish-ask": {
    name: Arg["text"]
  }
  "steward.npcs.publish-first": {
    name: Arg["text"]
  }
  "steward.npcs.publish-note": {
    count: Arg["number"]
  }
  "steward.npcs.published": {
    name: Arg["text"]
    version: Arg["number"]
  }
  "steward.npcs.publishing": Record<string, never>
  "steward.npcs.redo": Record<string, never>
  "steward.npcs.remove-answer": {
    index: Arg["number"]
  }
  "steward.npcs.remove-item": {
    slot: Arg["choice"]
  }
  "steward.npcs.remove-page": {
    index: Arg["number"]
  }
  "steward.npcs.removed": Record<string, never>
  "steward.npcs.search": Record<string, never>
  "steward.npcs.search-hint": Record<string, never>
  "steward.npcs.shortcut-cancel-drag": Record<string, never>
  "steward.npcs.shortcut-delete": Record<string, never>
  "steward.npcs.shortcut-deselect": Record<string, never>
  "steward.npcs.shortcut-edit-step": Record<string, never>
  "steward.npcs.shortcut-redo": Record<string, never>
  "steward.npcs.shortcut-undo": Record<string, never>
  "steward.npcs.skin": Record<string, never>
  "steward.npcs.skin-model": {
    model: Arg["choice"]
  }
  "steward.npcs.skin-not-saved": Record<string, never>
  "steward.npcs.skin-pending": Record<string, never>
  "steward.npcs.skin-portrait": Record<string, never>
  "steward.npcs.skin-size": {
    width: Arg["number"]
    height: Arg["number"]
  }
  "steward.npcs.skin-unreadable": Record<string, never>
  "steward.npcs.slot": {
    slot: Arg["choice"]
  }
  "steward.npcs.start": Record<string, never>
  "steward.npcs.start-here": Record<string, never>
  "steward.npcs.step-count": {
    count: Arg["number"]
  }
  "steward.npcs.step-deleted": {
    number: Arg["number"]
  }
  "steward.npcs.step-deleted-start": Record<string, never>
  "steward.npcs.step-named": {
    number: Arg["number"]
    text: Arg["text"]
  }
  "steward.npcs.step-number": {
    number: Arg["number"]
  }
  "steward.npcs.steps": Record<string, never>
  "steward.npcs.summary-missing": Record<string, never>
  "steward.npcs.summary-unlinked": Record<string, never>
  "steward.npcs.tab": {
    tab: Arg["choice"]
  }
  "steward.npcs.then": Record<string, never>
  "steward.npcs.then-end": Record<string, never>
  "steward.npcs.then-new": Record<string, never>
  "steward.npcs.then-step": {
    step: Arg["text"]
  }
  "steward.npcs.title": Record<string, never>
  "steward.npcs.too-long-short": Record<string, never>
  "steward.npcs.too-tall": {
    limit: Arg["number"]
  }
  "steward.npcs.undo": Record<string, never>
  "steward.npcs.unlinked": Record<string, never>
  "steward.npcs.unnamed": Record<string, never>
  "steward.npcs.upload-portrait": Record<string, never>
  "steward.npcs.upload-skin": Record<string, never>
  "steward.npcs.use-default-skin": Record<string, never>
  "steward.npcs.use-skin-portrait": Record<string, never>
  "steward.npcs.version": {
    number: Arg["number"]
  }
  "steward.npcs.version-changes": Record<string, never>
  "steward.npcs.version-initial": Record<string, never>
  "steward.npcs.version-no-changes": Record<string, never>
  "steward.npcs.versions": Record<string, never>
  "steward.npcs.versions-of": {
    name: Arg["text"]
  }
  "steward.npcs.warning-answer-wide": {
    number: Arg["number"]
    index: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.warning-step-wide": {
    number: Arg["number"]
    language: Arg["choice"]
  }
  "steward.npcs.warning-unlinked": {
    number: Arg["number"]
  }
  "steward.npcs.warnings": {
    count: Arg["number"]
  }
  "steward.npcs.warnings-heading": Record<string, never>
  "steward.npcs.world-filter": Record<string, never>
  "steward.npcs.zoom-in": Record<string, never>
  "steward.npcs.zoom-out": Record<string, never>
  "steward.operations.a-run": Record<string, never>
  "steward.operations.added": {
    size: Arg["text"]
  }
  "steward.operations.archives-pruned": {
    count: Arg["number"]
  }
  "steward.operations.archives-saved": {
    count: Arg["number"]
  }
  "steward.operations.ask": {
    kind: Arg["choice"]
  }
  "steward.operations.ask-warning": {
    kind: Arg["choice"]
  }
  "steward.operations.cancel": Record<string, never>
  "steward.operations.cancelled": {
    run: Arg["number"]
  }
  "steward.operations.cancelled-note": Record<string, never>
  "steward.operations.changed-artefacts": {
    count: Arg["number"]
  }
  "steward.operations.changed-services": {
    count: Arg["number"]
  }
  "steward.operations.confirm-local-replacements": Record<string, never>
  "steward.operations.duration": Record<string, never>
  "steward.operations.entered": {
    kind: Arg["text"]
    run: Arg["number"]
  }
  "steward.operations.freed": {
    size: Arg["text"]
  }
  "steward.operations.images-removed": {
    count: Arg["number"]
  }
  "steward.operations.includes-services": {
    services: Arg["text"]
  }
  "steward.operations.invalid-runs-page": Record<string, never>
  "steward.operations.local-replacement-digest": {
    digest: Arg["text"]
  }
  "steward.operations.local-replacement-image": {
    service: Arg["text"]
    installed: Arg["text"]
    proposed: Arg["text"]
  }
  "steward.operations.local-replacement-jar": {
    service: Arg["text"]
    installed: Arg["text"]
    proposed: Arg["text"]
  }
  "steward.operations.local-replacement-required": Record<string, never>
  "steward.operations.local-replacements-heading": Record<string, never>
  "steward.operations.more-notes": {
    count: Arg["number"]
  }
  "steward.operations.more-services": {
    count: Arg["number"]
  }
  "steward.operations.network": Record<string, never>
  "steward.operations.no-archives": Record<string, never>
  "steward.operations.no-change": Record<string, never>
  "steward.operations.no-earlier-than": Record<string, never>
  "steward.operations.no-eligible-updates-conflict": Record<string, never>
  "steward.operations.no-matching-runs": Record<string, never>
  "steward.operations.not-a-number": Record<string, never>
  "steward.operations.not-cancelled": {
    run: Arg["number"]
  }
  "steward.operations.not-started": Record<string, never>
  "steward.operations.note": {
    step: Arg["text"]
    why: Arg["text"]
  }
  "steward.operations.note-on": {
    step: Arg["text"]
    services: Arg["list"]
    why: Arg["text"]
  }
  "steward.operations.notes": Record<string, never>
  "steward.operations.nothing-to-do": Record<string, never>
  "steward.operations.nothing-written": Record<string, never>
  "steward.operations.now": {
    kind: Arg["choice"]
  }
  "steward.operations.plan-changed-conflict": Record<string, never>
  "steward.operations.players-back": {
    count: Arg["number"]
  }
  "steward.operations.players-moved": {
    count: Arg["number"]
    to: Arg["text"]
  }
  "steward.operations.players-none": Record<string, never>
  "steward.operations.remove-filter": {
    label: Arg["text"]
  }
  "steward.operations.requested-by": Record<string, never>
  "steward.operations.returned-to-page-1": Record<string, never>
  "steward.operations.run": {
    id: Arg["text"]
  }
  "steward.operations.run-again": Record<string, never>
  "steward.operations.run-again-title": {
    id: Arg["text"]
  }
  "steward.operations.run-count": {
    count: Arg["number"]
  }
  "steward.operations.run-starts": {
    at: Arg["text"]
  }
  "steward.operations.saved": {
    count: Arg["number"]
  }
  "steward.operations.saved-nothing": Record<string, never>
  "steward.operations.saved-safety": {
    count: Arg["number"]
  }
  "steward.operations.schedule-unreadable": Record<string, never>
  "steward.operations.scope": Record<string, never>
  "steward.operations.scoped": {
    ask: Arg["text"]
    services: Arg["list"]
  }
  "steward.operations.search-runs": Record<string, never>
  "steward.operations.search-runs-hint": Record<string, never>
  "steward.operations.services": {
    count: Arg["number"]
  }
  "steward.operations.showing-range": {
    from: Arg["number"]
    to: Arg["number"]
  }
  "steward.operations.stage": {
    stage: Arg["choice"]
  }
  "steward.operations.stages": Record<string, never>
  "steward.operations.standby-down": {
    time: Arg["text"]
  }
  "steward.operations.standby-up": {
    time: Arg["text"]
  }
  "steward.operations.started": Record<string, never>
  "steward.operations.state": Record<string, never>
  "steward.operations.step": {
    stage: Arg["choice"]
  }
  "steward.operations.still-running": Record<string, never>
  "steward.operations.title": Record<string, never>
  "steward.operations.unavailable": Record<string, never>
  "steward.operations.under-way": {
    kind: Arg["text"]
    run: Arg["number"]
    status: Arg["choice"]
  }
  "steward.operations.update-none-pending": Record<string, never>
  "steward.operations.update-summary": {
    count: Arg["number"]
    artefacts: Arg["text"]
  }
  "steward.overview.alerts-unavailable": Record<string, never>
  "steward.overview.alerts-unavailable-cause": {
    cause: Arg["text"]
  }
  "steward.overview.backup-run": {
    size: Arg["text"]
    count: Arg["number"]
  }
  "steward.overview.backups-unavailable": Record<string, never>
  "steward.overview.cores": {
    count: Arg["number"]
  }
  "steward.overview.game-and-community": Record<string, never>
  "steward.overview.gate-tip": {
    gate: Arg["choice"]
    at: Arg["instant"]
  }
  "steward.overview.gate-unavailable": Record<string, never>
  "steward.overview.gate-updating": Record<string, never>
  "steward.overview.healthy-tip": {
    at: Arg["instant"]
  }
  "steward.overview.host-unavailable": Record<string, never>
  "steward.overview.infrastructure": Record<string, never>
  "steward.overview.latest-backup": Record<string, never>
  "steward.overview.memory": Record<string, never>
  "steward.overview.network-state": {
    state: Arg["choice"]
  }
  "steward.overview.no-finished-backup": Record<string, never>
  "steward.overview.none": Record<string, never>
  "steward.overview.open-run": Record<string, never>
  "steward.overview.outages": {
    count: Arg["number"]
  }
  "steward.overview.outdated-count": {
    count: Arg["number"]
  }
  "steward.overview.players-transferring": Record<string, never>
  "steward.overview.players-unreported": Record<string, never>
  "steward.overview.season-live": Record<string, never>
  "steward.overview.services": Record<string, never>
  "steward.overview.services-down": {
    count: Arg["number"]
  }
  "steward.overview.uptime": Record<string, never>
  "steward.overview.used-of": {
    used: Arg["text"]
    total: Arg["text"]
  }
  "steward.payments.all-requests": Record<string, never>
  "steward.payments.amount": Record<string, never>
  "steward.payments.cancel-ask": Record<string, never>
  "steward.payments.cancel-note": {
    reference: Arg["text"]
  }
  "steward.payments.cancel-request": Record<string, never>
  "steward.payments.cancellation-pending": Record<string, never>
  "steward.payments.cancelled-request": {
    reference: Arg["text"]
  }
  "steward.payments.count": {
    count: Arg["number"]
  }
  "steward.payments.created": {
    at: Arg["instant"]
  }
  "steward.payments.days": Record<string, never>
  "steward.payments.deadline": Record<string, never>
  "steward.payments.donation": Record<string, never>
  "steward.payments.donation-total": {
    amount: Arg["text"]
  }
  "steward.payments.filter": Record<string, never>
  "steward.payments.history": Record<string, never>
  "steward.payments.keep-open": Record<string, never>
  "steward.payments.no-match": Record<string, never>
  "steward.payments.no-matched-amount": Record<string, never>
  "steward.payments.no-payment": {
    reference: Arg["text"]
  }
  "steward.payments.no-request": Record<string, never>
  "steward.payments.no-tab": Record<string, never>
  "steward.payments.not-open": {
    reference: Arg["text"]
  }
  "steward.payments.not-open-note": {
    was: Arg["text"]
  }
  "steward.payments.nothing-booked": Record<string, never>
  "steward.payments.only-overdue": Record<string, never>
  "steward.payments.open": Record<string, never>
  "steward.payments.overdue": Record<string, never>
  "steward.payments.paid": Record<string, never>
  "steward.payments.past-deadline": {
    count: Arg["number"]
  }
  "steward.payments.person": Record<string, never>
  "steward.payments.prices-and-bunq": Record<string, never>
  "steward.payments.range": {
    from: Arg["number"]
    to: Arg["number"]
    total: Arg["number"]
  }
  "steward.payments.received": Record<string, never>
  "steward.payments.received-amount": Record<string, never>
  "steward.payments.reference": Record<string, never>
  "steward.payments.requested": Record<string, never>
  "steward.payments.requests": Record<string, never>
  "steward.payments.search-hint": Record<string, never>
  "steward.payments.settle": Record<string, never>
  "steward.payments.settle-amount-with-donation": {
    total: Arg["text"]
    donation: Arg["text"]
  }
  "steward.payments.settle-ask": Record<string, never>
  "steward.payments.settle-days": {
    days: Arg["number"]
  }
  "steward.payments.settle-note": {
    reference: Arg["text"]
  }
  "steward.payments.settled": {
    reference: Arg["text"]
  }
  "steward.payments.settled-note": {
    days: Arg["number"]
    until: Arg["instant"]
  }
  "steward.payments.settlement-note": Record<string, never>
  "steward.payments.state": {
    status: Arg["choice"]
  }
  "steward.payments.status": Record<string, never>
  "steward.payments.tab": Record<string, never>
  "steward.payments.title": Record<string, never>
  "steward.pending.discard-all": Record<string, never>
  "steward.pending.discard-all-body": {
    count: Arg["number"]
  }
  "steward.pending.discard-all-title": Record<string, never>
  "steward.pending.draft-column": Record<string, never>
  "steward.pending.drafts-heading": Record<string, never>
  "steward.pending.empty": Record<string, never>
  "steward.pending.indicator-drafts": {
    count: Arg["number"]
  }
  "steward.pending.indicator-label": Record<string, never>
  "steward.pending.indicator-restarts": {
    count: Arg["number"]
  }
  "steward.pending.no-drafts": Record<string, never>
  "steward.pending.no-restarts": Record<string, never>
  "steward.pending.open-editor": Record<string, never>
  "steward.pending.restart-all": {
    count: Arg["number"]
  }
  "steward.pending.restarts-heading": Record<string, never>
  "steward.pending.saved-column": Record<string, never>
  "steward.pending.skip-agent": Record<string, never>
  "steward.pending.skip-resting": Record<string, never>
  "steward.pending.waiting-since": {
    when: Arg["text"]
  }
  "steward.people.access": Record<string, never>
  "steward.people.access-active-choice": Record<string, never>
  "steward.people.access-ended-choice": Record<string, never>
  "steward.people.access-remaining-choice": Record<string, never>
  "steward.people.access-revoked": {
    at: Arg["instant"]
  }
  "steward.people.access-scheduled-choice": Record<string, never>
  "steward.people.access-starts": {
    at: Arg["instant"]
  }
  "steward.people.actions-for": {
    name: Arg["text"]
  }
  "steward.people.active-until": {
    until: Arg["instant"]
  }
  "steward.people.admin": Record<string, never>
  "steward.people.admins": Record<string, never>
  "steward.people.armour": Record<string, never>
  "steward.people.armour-slot": {
    slot: Arg["choice"]
  }
  "steward.people.aura": Record<string, never>
  "steward.people.aura-set": {
    name: Arg["text"]
    aura: Arg["number"]
  }
  "steward.people.aura-title": Record<string, never>
  "steward.people.back": Record<string, never>
  "steward.people.begins": {
    at: Arg["instant"]
  }
  "steward.people.below-too": {
    count: Arg["number"]
  }
  "steward.people.chosen-in-discord": Record<string, never>
  "steward.people.copy-discord-id": Record<string, never>
  "steward.people.copy-minecraft-uuid": Record<string, never>
  "steward.people.count": {
    count: Arg["number"]
  }
  "steward.people.counted": {
    counted: Arg["duration"]
    becoming: Arg["duration"]
    usable: Arg["choice"]
  }
  "steward.people.country": Record<string, never>
  "steward.people.discord": Record<string, never>
  "steward.people.discord-id-copied": Record<string, never>
  "steward.people.edit-aura": Record<string, never>
  "steward.people.edit-in-game": {
    container: Arg["choice"]
  }
  "steward.people.edit-playtime": Record<string, never>
  "steward.people.edit-spins": Record<string, never>
  "steward.people.editor-link-required": Record<string, never>
  "steward.people.editor-not-opened": Record<string, never>
  "steward.people.editor-opened": {
    server: Arg["text"]
  }
  "steward.people.ender-chest": Record<string, never>
  "steward.people.exact-tip": {
    at: Arg["instant"]
  }
  "steward.people.expired": {
    at: Arg["instant"]
  }
  "steward.people.filter": Record<string, never>
  "steward.people.filter-items": Record<string, never>
  "steward.people.filter-name": Record<string, never>
  "steward.people.grant": Record<string, never>
  "steward.people.grant-access": Record<string, never>
  "steward.people.grant-title": {
    name: Arg["text"]
  }
  "steward.people.grant-window": {
    from: Arg["instant"]
    until: Arg["instant"]
  }
  "steward.people.granted": Record<string, never>
  "steward.people.granted-by": {
    name: Arg["text"]
  }
  "steward.people.hotbar": Record<string, never>
  "steward.people.hours": Record<string, never>
  "steward.people.inspect-current": {
    server: Arg["text"]
    mode: Arg["choice"]
  }
  "steward.people.inventories": Record<string, never>
  "steward.people.inventory-grid": Record<string, never>
  "steward.people.inventory-refresh-failed": Record<string, never>
  "steward.people.inventory-removal": Record<string, never>
  "steward.people.inventory-saved": {
    at: Arg["instant"]
  }
  "steward.people.inventory-server": Record<string, never>
  "steward.people.inventory-slot": {
    item: Arg["text"]
    amount: Arg["number"]
    container: Arg["choice"]
    slot: Arg["number"]
  }
  "steward.people.language": Record<string, never>
  "steward.people.language-default": Record<string, never>
  "steward.people.last-seen": Record<string, never>
  "steward.people.linked-at": {
    at: Arg["instant"]
  }
  "steward.people.main-inventory": Record<string, never>
  "steward.people.make-admin": Record<string, never>
  "steward.people.make-admin-title": {
    name: Arg["text"]
  }
  "steward.people.member": {
    state: Arg["choice"]
  }
  "steward.people.minecraft": Record<string, never>
  "steward.people.minecraft-uuid-copied": Record<string, never>
  "steward.people.minutes": Record<string, never>
  "steward.people.mode": {
    mode: Arg["choice"]
  }
  "steward.people.most-days": {
    most: Arg["number"]
  }
  "steward.people.never-seen": Record<string, never>
  "steward.people.next": Record<string, never>
  "steward.people.no-access": Record<string, never>
  "steward.people.no-entry": Record<string, never>
  "steward.people.no-inventory": Record<string, never>
  "steward.people.no-items-match": Record<string, never>
  "steward.people.no-longer-admin": Record<string, never>
  "steward.people.no-match": Record<string, never>
  "steward.people.no-pack": Record<string, never>
  "steward.people.no-pack-tip": {
    by: Arg["text"]
    at: Arg["instant"]
  }
  "steward.people.no-payment": Record<string, never>
  "steward.people.no-period": Record<string, never>
  "steward.people.nobody": Record<string, never>
  "steward.people.none-linked": Record<string, never>
  "steward.people.none-running": Record<string, never>
  "steward.people.not-chosen": Record<string, never>
  "steward.people.not-linked": Record<string, never>
  "steward.people.not-linked-tip": {
    paid: Arg["choice"]
  }
  "steward.people.nothing-to-revoke": Record<string, never>
  "steward.people.nothing-to-unlink": Record<string, never>
  "steward.people.occupied-slots": Record<string, never>
  "steward.people.online": Record<string, never>
  "steward.people.only-linked": Record<string, never>
  "steward.people.only-unlinked": Record<string, never>
  "steward.people.over": Record<string, never>
  "steward.people.pack": {
    exempted: Arg["choice"]
  }
  "steward.people.pack-changed": {
    exempted: Arg["choice"]
  }
  "steward.people.pack-title": {
    exempted: Arg["choice"]
    name: Arg["text"]
  }
  "steward.people.payment-open": Record<string, never>
  "steward.people.periods": Record<string, never>
  "steward.people.person": Record<string, never>
  "steward.people.playtime": Record<string, never>
  "steward.people.playtime-from": {
    time: Arg["duration"]
  }
  "steward.people.playtime-set": {
    name: Arg["text"]
  }
  "steward.people.playtime-title": Record<string, never>
  "steward.people.previous": Record<string, never>
  "steward.people.range": {
    from: Arg["number"]
    to: Arg["number"]
    total: Arg["number"]
  }
  "steward.people.refresh-first": {
    server: Arg["text"]
  }
  "steward.people.refresh-inventory": Record<string, never>
  "steward.people.refresh-limbo": Record<string, never>
  "steward.people.refresh-transfer": Record<string, never>
  "steward.people.refresh-unknown": Record<string, never>
  "steward.people.removal-details": Record<string, never>
  "steward.people.removal-position": {
    container: Arg["choice"]
    slot: Arg["number"]
  }
  "steward.people.removal-receipt": Record<string, never>
  "steward.people.remove-stack": {
    item: Arg["text"]
    amount: Arg["number"]
  }
  "steward.people.request": Record<string, never>
  "steward.people.request-gone": {
    source: Arg["choice"]
  }
  "steward.people.revoke": Record<string, never>
  "steward.people.revoke-admin": Record<string, never>
  "steward.people.revoke-admin-note": {
    branch: Arg["number"]
  }
  "steward.people.revoke-admin-title": {
    name: Arg["text"]
  }
  "steward.people.revoke-note": Record<string, never>
  "steward.people.revoke-title": Record<string, never>
  "steward.people.revoked": {
    at: Arg["instant"]
  }
  "steward.people.revoked-for": {
    count: Arg["number"]
  }
  "steward.people.root-admin": Record<string, never>
  "steward.people.running": Record<string, never>
  "steward.people.seen-at": {
    at: Arg["instant"]
  }
  "steward.people.some-admin": Record<string, never>
  "steward.people.source": {
    source: Arg["choice"]
  }
  "steward.people.source-column": Record<string, never>
  "steward.people.spins": Record<string, never>
  "steward.people.spins-set": {
    name: Arg["text"]
    spins: Arg["number"]
  }
  "steward.people.spins-title": Record<string, never>
  "steward.people.stack": {
    item: Arg["text"]
    amount: Arg["number"]
  }
  "steward.people.stack-amount": {
    amount: Arg["number"]
  }
  "steward.people.stack-contents": {
    count: Arg["number"]
  }
  "steward.people.stack-damage": {
    damage: Arg["number"]
  }
  "steward.people.stack-durability": {
    remaining: Arg["number"]
    max: Arg["number"]
  }
  "steward.people.stack-remove": Record<string, never>
  "steward.people.stack-removed": {
    item: Arg["text"]
    amount: Arg["number"]
  }
  "steward.people.state": Record<string, never>
  "steward.people.stored-removal": {
    server: Arg["text"]
    mode: Arg["choice"]
  }
  "steward.people.supporter": Record<string, never>
  "steward.people.supporters": Record<string, never>
  "steward.people.thrown-out": Record<string, never>
  "steward.people.time-zone": Record<string, never>
  "steward.people.title": Record<string, never>
  "steward.people.unknown-person": Record<string, never>
  "steward.people.unlink": Record<string, never>
  "steward.people.unlink-title": Record<string, never>
  "steward.people.unlinked": Record<string, never>
  "steward.people.window": Record<string, never>
  "steward.router.access-needed": Record<string, never>
  "steward.router.active": Record<string, never>
  "steward.router.admins": Record<string, never>
  "steward.router.admins-on-it": {
    count: Arg["number"]
  }
  "steward.router.admins-stay": {
    count: Arg["number"]
  }
  "steward.router.admins-to": {
    server: Arg["text"]
  }
  "steward.router.admins-wait": Record<string, never>
  "steward.router.after-switch": Record<string, never>
  "steward.router.arrived": {
    arrived: Arg["number"]
    total: Arg["number"]
  }
  "steward.router.at-launch": Record<string, never>
  "steward.router.at-time": {
    at: Arg["instant"]
  }
  "steward.router.back": Record<string, never>
  "steward.router.back-to": {
    mode: Arg["text"]
  }
  "steward.router.bought-in-advance": Record<string, never>
  "steward.router.by-hand-tip": {
    by: Arg["text"]
    at: Arg["instant"]
  }
  "steward.router.change": Record<string, never>
  "steward.router.change-to": {
    at: Arg["instant"]
  }
  "steward.router.close-season": Record<string, never>
  "steward.router.close-title": Record<string, never>
  "steward.router.close-until": {
    at: Arg["instant"]
  }
  "steward.router.close-until-title": {
    at: Arg["instant"]
  }
  "steward.router.closed": Record<string, never>
  "steward.router.closed-for": Record<string, never>
  "steward.router.closed-for-length": {
    length: Arg["duration"]
  }
  "steward.router.date-title": Record<string, never>
  "steward.router.done": {
    change: Arg["choice"]
  }
  "steward.router.end-maintenance": Record<string, never>
  "steward.router.end-maintenance-title": Record<string, never>
  "steward.router.every-member": Record<string, never>
  "steward.router.failed-after": {
    length: Arg["duration"]
  }
  "steward.router.fallback-scope": {
    count: Arg["number"]
    minutes: Arg["number"]
  }
  "steward.router.finished": Record<string, never>
  "steward.router.from-now": Record<string, never>
  "steward.router.game-mode": Record<string, never>
  "steward.router.gate": {
    gate: Arg["choice"]
  }
  "steward.router.gate-cached": Record<string, never>
  "steward.router.gate-details": Record<string, never>
  "steward.router.gate-unavailable": {
    cause: Arg["choice"]
  }
  "steward.router.gate-updating": Record<string, never>
  "steward.router.in-waiting-room": {
    count: Arg["number"]
  }
  "steward.router.key-next": Record<string, never>
  "steward.router.key-tip": Record<string, never>
  "steward.router.land-in": Record<string, never>
  "steward.router.last-on": Record<string, never>
  "steward.router.last-switch": Record<string, never>
  "steward.router.launch-date": Record<string, never>
  "steward.router.launch-now": Record<string, never>
  "steward.router.launch-now-title": Record<string, never>
  "steward.router.launch-title": Record<string, never>
  "steward.router.let-in": {
    count: Arg["number"]
  }
  "steward.router.let-in-uncounted": Record<string, never>
  "steward.router.lost": Record<string, never>
  "steward.router.maintenance": Record<string, never>
  "steward.router.maintenance-for": {
    length: Arg["duration"]
  }
  "steward.router.maintenance-state": {
    state: Arg["choice"]
  }
  "steward.router.maintenance-title": Record<string, never>
  "steward.router.mode": Record<string, never>
  "steward.router.mode-switch": Record<string, never>
  "steward.router.moved": Record<string, never>
  "steward.router.moved-to": {
    count: Arg["number"]
    server: Arg["text"]
  }
  "steward.router.next": Record<string, never>
  "steward.router.no-access": Record<string, never>
  "steward.router.no-access-after": Record<string, never>
  "steward.router.no-launch-date": Record<string, never>
  "steward.router.nobody": Record<string, never>
  "steward.router.none": Record<string, never>
  "steward.router.not-in-past": {
    earliest: Arg["instant"]
  }
  "steward.router.not-set": Record<string, never>
  "steward.router.nothing": Record<string, never>
  "steward.router.now": {
    now: Arg["choice"]
  }
  "steward.router.now-at": {
    at: Arg["instant"]
  }
  "steward.router.now-heading": Record<string, never>
  "steward.router.observed-hold": {
    hold: Arg["choice"]
  }
  "steward.router.open-again": Record<string, never>
  "steward.router.open-log": Record<string, never>
  "steward.router.open-on": {
    at: Arg["instant"]
  }
  "steward.router.opening": {
    opening: Arg["choice"]
  }
  "steward.router.opens": Record<string, never>
  "steward.router.opens-at": {
    at: Arg["instant"]
  }
  "steward.router.opens-title": Record<string, never>
  "steward.router.path-known-login": Record<string, never>
  "steward.router.path-release": Record<string, never>
  "steward.router.path-server-list": Record<string, never>
  "steward.router.path-state": {
    state: Arg["choice"]
  }
  "steward.router.path-unknown-login": Record<string, never>
  "steward.router.pending-handshakes": {
    count: Arg["number"]
  }
  "steward.router.periods": Record<string, never>
  "steward.router.periods-move": {
    count: Arg["number"]
    days: Arg["number"]
  }
  "steward.router.periods-start-now": {
    count: Arg["number"]
  }
  "steward.router.periods-start-then": {
    count: Arg["number"]
  }
  "steward.router.players-heading": Record<string, never>
  "steward.router.players-on": {
    count: Arg["number"]
  }
  "steward.router.proxy-scope": {
    count: Arg["number"]
  }
  "steward.router.reason": Record<string, never>
  "steward.router.reason-placeholder": Record<string, never>
  "steward.router.released": {
    released: Arg["number"]
    total: Arg["number"]
  }
  "steward.router.requested-by": Record<string, never>
  "steward.router.round-ends": Record<string, never>
  "steward.router.run": {
    state: Arg["choice"]
  }
  "steward.router.running-for": {
    length: Arg["duration"]
  }
  "steward.router.server": {
    state: Arg["choice"]
  }
  "steward.router.server-works": Record<string, never>
  "steward.router.set-date-title": Record<string, never>
  "steward.router.set-launch-date": Record<string, never>
  "steward.router.since-at": {
    at: Arg["instant"]
  }
  "steward.router.start": Record<string, never>
  "steward.router.start-maintenance": Record<string, never>
  "steward.router.start-tip": {
    server: Arg["text"]
    mode: Arg["text"]
  }
  "steward.router.stay-maintenance": {
    count: Arg["number"]
  }
  "steward.router.step": {
    step: Arg["number"]
  }
  "steward.router.step-start": {
    server: Arg["text"]
  }
  "steward.router.step-stop": {
    server: Arg["text"]
  }
  "steward.router.step-to-server": {
    server: Arg["text"]
  }
  "steward.router.step-to-waiting-room": Record<string, never>
  "steward.router.stop": Record<string, never>
  "steward.router.stop-tip": {
    server: Arg["text"]
    mode: Arg["text"]
  }
  "steward.router.switch-busy": Record<string, never>
  "steward.router.switch-failed": {
    server: Arg["text"]
  }
  "steward.router.switch-mode": Record<string, never>
  "steward.router.switch-title": {
    mode: Arg["text"]
  }
  "steward.router.switch-waiting": {
    server: Arg["text"]
  }
  "steward.router.tab": Record<string, never>
  "steward.router.to-closed-screen": {
    count: Arg["number"]
  }
  "steward.router.to-countdown": {
    count: Arg["number"]
  }
  "steward.router.to-waiting-room": {
    count: Arg["number"]
  }
  "steward.router.took": {
    length: Arg["duration"]
  }
  "steward.router.try-again": Record<string, never>
  "steward.router.until-runs": {
    server: Arg["text"]
  }
  "steward.router.until-then": Record<string, never>
  "steward.router.waiting-room": Record<string, never>
  "steward.router.waiting-room-tip": Record<string, never>
  "steward.router.waiting-room-unavailable": Record<string, never>
  "steward.router.waiting-switch": {
    count: Arg["number"]
  }
  "steward.router.waiting-switch-uncounted": Record<string, never>
  "steward.router.without-access": Record<string, never>
  "steward.router.without-access-count": {
    count: Arg["number"]
  }
  "steward.said.announcement-deleted": {
    language: Arg["text"]
  }
  "steward.said.channels-not-published": Record<string, never>
  "steward.said.guild-not-listed": Record<string, never>
  "steward.said.guild-roles-not-listed": Record<string, never>
  "steward.said.message": Record<string, never>
  "steward.said.no-guild-id": Record<string, never>
  "steward.said.not-announced": {
    language: Arg["text"]
  }
  "steward.said.not-edited": {
    language: Arg["text"]
  }
  "steward.said.roles-not-published": Record<string, never>
  "steward.said.setting": {
    network: Arg["choice"]
    service: Arg["text"]
    live: Arg["choice"]
  }
  "steward.said.setting-unchecked": {
    service: Arg["text"]
    live: Arg["choice"]
  }
  "steward.said.words": {
    text: Arg["text"]
  }
  "steward.service-page.add-plugin": Record<string, never>
  "steward.service-page.added": Record<string, never>
  "steward.service-page.agent-not-yet": Record<string, never>
  "steward.service-page.agent-silent": Record<string, never>
  "steward.service-page.agent-unknown": Record<string, never>
  "steward.service-page.anchor-evicted": Record<string, never>
  "steward.service-page.apply-and-restart": Record<string, never>
  "steward.service-page.arrives": {
    file: Arg["text"]
  }
  "steward.service-page.back-to-overview": Record<string, never>
  "steward.service-page.charts": Record<string, never>
  "steward.service-page.check-updates": Record<string, never>
  "steward.service-page.commands": Record<string, never>
  "steward.service-page.config-file": Record<string, never>
  "steward.service-page.config-file-for": {
    plugin: Arg["text"]
    file: Arg["text"]
  }
  "steward.service-page.config-files": Record<string, never>
  "steward.service-page.config-files-for": {
    plugin: Arg["text"]
  }
  "steward.service-page.console": Record<string, never>
  "steward.service-page.cpu": Record<string, never>
  "steward.service-page.diagnostic-tail": Record<string, never>
  "steward.service-page.diagnostic-unavailable": Record<string, never>
  "steward.service-page.disk": Record<string, never>
  "steward.service-page.download": Record<string, never>
  "steward.service-page.exit-code": Record<string, never>
  "steward.service-page.find": Record<string, never>
  "steward.service-page.find-in": Record<string, never>
  "steward.service-page.given": Record<string, never>
  "steward.service-page.going-offline": Record<string, never>
  "steward.service-page.group": {
    group: Arg["choice"]
  }
  "steward.service-page.held-back": Record<string, never>
  "steward.service-page.held-down": Record<string, never>
  "steward.service-page.hide-charts": Record<string, never>
  "steward.service-page.incident": Record<string, never>
  "steward.service-page.install": {
    title: Arg["text"]
  }
  "steward.service-page.installed-by": {
    release: Arg["text"]
  }
  "steward.service-page.jar-version": {
    version: Arg["text"]
  }
  "steward.service-page.last-checked": {
    when: Arg["text"]
  }
  "steward.service-page.last-failed-run": Record<string, never>
  "steward.service-page.last-run": Record<string, never>
  "steward.service-page.line-count": {
    lines: Arg["number"]
  }
  "steward.service-page.lines": Record<string, never>
  "steward.service-page.local-build-replace": Record<string, never>
  "steward.service-page.log": Record<string, never>
  "steward.service-page.log-gap": Record<string, never>
  "steward.service-page.log-unreachable": Record<string, never>
  "steward.service-page.matches": {
    count: Arg["number"]
  }
  "steward.service-page.more-actions": Record<string, never>
  "steward.service-page.newest": Record<string, never>
  "steward.service-page.no-build": Record<string, never>
  "steward.service-page.no-build-for": {
    version: Arg["text"]
  }
  "steward.service-page.no-log-matches": Record<string, never>
  "steward.service-page.no-readings": Record<string, never>
  "steward.service-page.no-volume": Record<string, never>
  "steward.service-page.not-added": Record<string, never>
  "steward.service-page.not-in-stack": {
    service: Arg["text"]
  }
  "steward.service-page.not-in-stack-detail": Record<string, never>
  "steward.service-page.not-installed": Record<string, never>
  "steward.service-page.not-sent": Record<string, never>
  "steward.service-page.not-yet-installed": Record<string, never>
  "steward.service-page.nothing-found": Record<string, never>
  "steward.service-page.nothing-installed": Record<string, never>
  "steward.service-page.nothing-older": Record<string, never>
  "steward.service-page.nothing-on": {
    loader: Arg["text"]
    version: Arg["text"]
  }
  "steward.service-page.offline": Record<string, never>
  "steward.service-page.on-modrinth": {
    title: Arg["text"]
  }
  "steward.service-page.plugin-added": {
    title: Arg["text"]
  }
  "steward.service-page.plugin-update-available": Record<string, never>
  "steward.service-page.plugins": Record<string, never>
  "steward.service-page.ram": Record<string, never>
  "steward.service-page.range": Record<string, never>
  "steward.service-page.reading": {
    metric: Arg["text"]
    at: Arg["instant"]
  }
  "steward.service-page.recreate-service": {
    service: Arg["text"]
  }
  "steward.service-page.recreate-title": {
    service: Arg["text"]
  }
  "steward.service-page.release-version": {
    release: Arg["text"]
  }
  "steward.service-page.remove-jar": {
    jar: Arg["text"]
  }
  "steward.service-page.remove-jar-and-folder": {
    jar: Arg["text"]
    folder: Arg["text"]
  }
  "steward.service-page.remove-plugin": {
    name: Arg["text"]
  }
  "steward.service-page.remove-title": {
    name: Arg["text"]
  }
  "steward.service-page.restart-pending": Record<string, never>
  "steward.service-page.restart-pending-detail": {
    service: Arg["text"]
  }
  "steward.service-page.resting-first": Record<string, never>
  "steward.service-page.rollback": Record<string, never>
  "steward.service-page.rollback-warning": {
    service: Arg["text"]
  }
  "steward.service-page.search-modrinth": Record<string, never>
  "steward.service-page.search-placeholder": Record<string, never>
  "steward.service-page.send": Record<string, never>
  "steward.service-page.send-line": Record<string, never>
  "steward.service-page.session-ended": Record<string, never>
  "steward.service-page.settings": Record<string, never>
  "steward.service-page.stopped-log": Record<string, never>
  "steward.service-page.the-jar": Record<string, never>
  "steward.service-page.uncheckable": {
    error: Arg["text"]
  }
  "steward.service-page.update-available": Record<string, never>
  "steward.service-page.waiting-for-log": Record<string, never>
  "steward.service.by-hand": Record<string, never>
  "steward.service.docker-state": {
    state: Arg["text"]
  }
  "steward.service.exited": {
    code: Arg["number"]
    at: Arg["instant"]
  }
  "steward.service.health": {
    health: Arg["text"]
  }
  "steward.service.health-expired": Record<string, never>
  "steward.service.health-retrying": Record<string, never>
  "steward.service.health-unreadable": Record<string, never>
  "steward.service.healthy-tip": Record<string, never>
  "steward.service.held-since": {
    since: Arg["instant"]
    state: Arg["text"]
  }
  "steward.service.name": {
    service: Arg["choice"]
  }
  "steward.service.no-health": Record<string, never>
  "steward.service.not-read": Record<string, never>
  "steward.service.starting": Record<string, never>
  "steward.service.state": {
    state: Arg["choice"]
  }
  "steward.service.unhealthy": Record<string, never>
  "steward.settings-kit.add-suggestion": {
    name: Arg["text"]
  }
  "steward.settings-kit.alerts-thresholds": Record<string, never>
  "steward.settings-kit.appearance-colours": Record<string, never>
  "steward.settings-kit.appearance-sounds": Record<string, never>
  "steward.settings-kit.apply-draft": Record<string, never>
  "steward.settings-kit.backup-retention": Record<string, never>
  "steward.settings-kit.backup-retention-monthly-off": Record<string, never>
  "steward.settings-kit.backup-retention-weekly-off": Record<string, never>
  "steward.settings-kit.backup-schedule": Record<string, never>
  "steward.settings-kit.backup-schedule-disabled": Record<string, never>
  "steward.settings-kit.backup-schedule-no-day": Record<string, never>
  "steward.settings-kit.backup-storage": Record<string, never>
  "steward.settings-kit.border-add-area": Record<string, never>
  "steward.settings-kit.border-add-corners": Record<string, never>
  "steward.settings-kit.border-add-world": Record<string, never>
  "steward.settings-kit.border-corner-axis": {
    index: Arg["number"]
    axis: Arg["text"]
  }
  "steward.settings-kit.border-corners": {
    count: Arg["number"]
  }
  "steward.settings-kit.border-no-corners": Record<string, never>
  "steward.settings-kit.border-no-worlds": Record<string, never>
  "steward.settings-kit.border-plan": {
    world: Arg["text"]
  }
  "steward.settings-kit.border-vanilla": Record<string, never>
  "steward.settings-kit.border-wall-prefix": Record<string, never>
  "steward.settings-kit.bunq-polling": Record<string, never>
  "steward.settings-kit.chip-removed": {
    name: Arg["text"]
  }
  "steward.settings-kit.conflict-blocks": Record<string, never>
  "steward.settings-kit.conflict-draft": Record<string, never>
  "steward.settings-kit.conflict-empty": Record<string, never>
  "steward.settings-kit.conflict-latest": Record<string, never>
  "steward.settings-kit.conflict-note": Record<string, never>
  "steward.settings-kit.conflict-title": Record<string, never>
  "steward.settings-kit.corner-moved": Record<string, never>
  "steward.settings-kit.corner-new": {
    index: Arg["number"]
  }
  "steward.settings-kit.corner-restore": {
    index: Arg["number"]
  }
  "steward.settings-kit.corner-revert": {
    index: Arg["number"]
    axis: Arg["text"]
    value: Arg["text"]
  }
  "steward.settings-kit.corner-revert-area": Record<string, never>
  "steward.settings-kit.corner-was": {
    index: Arg["number"]
  }
  "steward.settings-kit.corners-minimum": Record<string, never>
  "steward.settings-kit.default-on-save": Record<string, never>
  "steward.settings-kit.discard-edit": {
    setting: Arg["text"]
  }
  "steward.settings-kit.discord-bind": {
    language: Arg["text"]
  }
  "steward.settings-kit.discord-country-fallback": Record<string, never>
  "steward.settings-kit.discord-country-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.discord-emoji-preview": Record<string, never>
  "steward.settings-kit.discord-extra-language": {
    language: Arg["text"]
  }
  "steward.settings-kit.discord-no-countries": Record<string, never>
  "steward.settings-kit.discord-not-set-up": Record<string, never>
  "steward.settings-kit.discord-not-set-up-note": {
    language: Arg["text"]
  }
  "steward.settings-kit.discord-onboarding-channels": Record<string, never>
  "steward.settings-kit.discord-role-missing": Record<string, never>
  "steward.settings-kit.discord-role-observed": {
    time: Arg["text"]
  }
  "steward.settings-kit.discord-role-pick-again": Record<string, never>
  "steward.settings-kit.discord-role-server": {
    id: Arg["text"]
  }
  "steward.settings-kit.discord-role-unassignable": Record<string, never>
  "steward.settings-kit.discord-roles": Record<string, never>
  "steward.settings-kit.discord-timers": Record<string, never>
  "steward.settings-kit.draft-applied": Record<string, never>
  "steward.settings-kit.duel-kit-german-fallback": Record<string, never>
  "steward.settings-kit.duel-kits-limit": {
    count: Arg["number"]
    most: Arg["number"]
  }
  "steward.settings-kit.duels-areas": Record<string, never>
  "steward.settings-kit.duels-arena-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.duels-exit-overlap": {
    area: Arg["text"]
  }
  "steward.settings-kit.duels-items-count": {
    count: Arg["number"]
  }
  "steward.settings-kit.duels-negotiation-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.duels-plan": Record<string, never>
  "steward.settings-kit.duels-spots": Record<string, never>
  "steward.settings-kit.duplicate": {
    name: Arg["text"]
  }
  "steward.settings-kit.duplicate-entry": Record<string, never>
  "steward.settings-kit.empty-entry": Record<string, never>
  "steward.settings-kit.english-default": Record<string, never>
  "steward.settings-kit.environment": Record<string, never>
  "steward.settings-kit.environment-agent": Record<string, never>
  "steward.settings-kit.environment-bunq": Record<string, never>
  "steward.settings-kit.environment-port": Record<string, never>
  "steward.settings-kit.field-actions": {
    setting: Arg["text"]
  }
  "steward.settings-kit.gameplay-add-board": Record<string, never>
  "steward.settings-kit.gameplay-board-at": {
    world: Arg["text"]
    x: Arg["number"]
    y: Arg["number"]
    z: Arg["number"]
  }
  "steward.settings-kit.gameplay-deaths": Record<string, never>
  "steward.settings-kit.gameplay-no-boards": Record<string, never>
  "steward.settings-kit.gameplay-rails": Record<string, never>
  "steward.settings-kit.gameplay-set-station": Record<string, never>
  "steward.settings-kit.gameplay-tunnel-miner": Record<string, never>
  "steward.settings-kit.help-for": {
    setting: Arg["text"]
  }
  "steward.settings-kit.hg-distances": Record<string, never>
  "steward.settings-kit.hg-loot-point": Record<string, never>
  "steward.settings-kit.hg-no-loot": Record<string, never>
  "steward.settings-kit.hg-round": Record<string, never>
  "steward.settings-kit.hg-tier-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.languages-legacy": Record<string, never>
  "steward.settings-kit.languages-legacy-regions": {
    regions: Arg["text"]
  }
  "steward.settings-kit.languages-legacy-remove-body": {
    language: Arg["text"]
  }
  "steward.settings-kit.languages-legacy-remove-body-unused": {
    language: Arg["text"]
  }
  "steward.settings-kit.languages-legacy-remove-title": {
    language: Arg["text"]
  }
  "steward.settings-kit.languages-open-access": Record<string, never>
  "steward.settings-kit.languages-open-onboarding": Record<string, never>
  "steward.settings-kit.languages-supported": Record<string, never>
  "steward.settings-kit.languages-unbound": Record<string, never>
  "steward.settings-kit.languages-unbound-note": {
    languages: Arg["text"]
  }
  "steward.settings-kit.limbo-world": Record<string, never>
  "steward.settings-kit.live-badge": Record<string, never>
  "steward.settings-kit.loading-options": Record<string, never>
  "steward.settings-kit.milestones-add-border-region": {
    world: Arg["text"]
  }
  "steward.settings-kit.milestones-all-border-polygons": {
    world: Arg["text"]
  }
  "steward.settings-kit.milestones-empty": Record<string, never>
  "steward.settings-kit.milestones-fallback": Record<string, never>
  "steward.settings-kit.milestones-missing-border": {
    world: Arg["text"]
  }
  "steward.settings-kit.milestones-no-border-polygons": {
    world: Arg["text"]
  }
  "steward.settings-kit.milestones-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.milestones-objective-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.milestones-remove-reward": Record<string, never>
  "steward.settings-kit.nametags-appearance": Record<string, never>
  "steward.settings-kit.nametags-visibility": Record<string, never>
  "steward.settings-kit.next-run-preview": {
    at: Arg["text"]
  }
  "steward.settings-kit.not-published": {
    service: Arg["text"]
  }
  "steward.settings-kit.onboarding-language-choice": Record<string, never>
  "steward.settings-kit.owner-provisioning": Record<string, never>
  "steward.settings-kit.owner-provisioning-tip": Record<string, never>
  "steward.settings-kit.owner-repository": Record<string, never>
  "steward.settings-kit.owner-repository-tip": Record<string, never>
  "steward.settings-kit.permission-admin": Record<string, never>
  "steward.settings-kit.permission-admin-tip": Record<string, never>
  "steward.settings-kit.permission-step-up": Record<string, never>
  "steward.settings-kit.permission-step-up-mixed": Record<string, never>
  "steward.settings-kit.permission-step-up-mixed-tip": Record<string, never>
  "steward.settings-kit.permission-step-up-tip": Record<string, never>
  "steward.settings-kit.plan-close": Record<string, never>
  "steward.settings-kit.plan-close-hint": Record<string, never>
  "steward.settings-kit.plan-corner": {
    index: Arg["number"]
    area: Arg["text"]
    x: Arg["number"]
    z: Arg["number"]
  }
  "steward.settings-kit.plan-exception-at": {
    label: Arg["text"]
    y: Arg["number"]
  }
  "steward.settings-kit.plan-exception-stack": {
    count: Arg["number"]
    x: Arg["number"]
    z: Arg["number"]
  }
  "steward.settings-kit.plan-expand": Record<string, never>
  "steward.settings-kit.plan-fit": Record<string, never>
  "steward.settings-kit.plan-layer-failed": {
    layer: Arg["text"]
  }
  "steward.settings-kit.plan-layer-protected-areas": Record<string, never>
  "steward.settings-kit.plan-layer-saved": Record<string, never>
  "steward.settings-kit.plan-layer-spawn-exceptions": Record<string, never>
  "steward.settings-kit.plan-layer-spawn-point": Record<string, never>
  "steward.settings-kit.plan-layer-start-border": Record<string, never>
  "steward.settings-kit.plan-layers": Record<string, never>
  "steward.settings-kit.plan-select-area-hint": Record<string, never>
  "steward.settings-kit.plan-select-area-map-hint": Record<string, never>
  "steward.settings-kit.plan-start-border-hint": {
    diameter: Arg["number"]
    x: Arg["number"]
    z: Arg["number"]
  }
  "steward.settings-kit.plan-terrain-failed": Record<string, never>
  "steward.settings-kit.plan-terrain-from": {
    date: Arg["text"]
  }
  "steward.settings-kit.plan-terrain-pending": Record<string, never>
  "steward.settings-kit.plan-terrain-retry": Record<string, never>
  "steward.settings-kit.plan-terrain-unavailable": Record<string, never>
  "steward.settings-kit.plan-view": Record<string, never>
  "steward.settings-kit.plan-world-draft-dot": {
    world: Arg["text"]
  }
  "steward.settings-kit.plan-zoom-in": Record<string, never>
  "steward.settings-kit.plan-zoom-out": Record<string, never>
  "steward.settings-kit.position": Record<string, never>
  "steward.settings-kit.prestige-admin-badge": Record<string, never>
  "steward.settings-kit.prestige-colour": Record<string, never>
  "steward.settings-kit.prestige-hours": Record<string, never>
  "steward.settings-kit.prestige-tiers": Record<string, never>
  "steward.settings-kit.prices-donations": Record<string, never>
  "steward.settings-kit.prices-no-tiers": Record<string, never>
  "steward.settings-kit.proxy-gate": Record<string, never>
  "steward.settings-kit.proxy-pack": Record<string, never>
  "steward.settings-kit.proxy-queue": Record<string, never>
  "steward.settings-kit.reset": {
    setting: Arg["text"]
  }
  "steward.settings-kit.restart-badge": Record<string, never>
  "steward.settings-kit.restart-band": {
    service: Arg["text"]
  }
  "steward.settings-kit.review-conflict": Record<string, never>
  "steward.settings-kit.row-actions": Record<string, never>
  "steward.settings-kit.saved-override": Record<string, never>
  "steward.settings-kit.saved-value": {
    value: Arg["text"]
  }
  "steward.settings-kit.scope-badge": {
    scope: Arg["text"]
  }
  "steward.settings-kit.season-players": Record<string, never>
  "steward.settings-kit.season-section": Record<string, never>
  "steward.settings-kit.secret-agent": Record<string, never>
  "steward.settings-kit.secret-authenticator": Record<string, never>
  "steward.settings-kit.secret-backup": Record<string, never>
  "steward.settings-kit.secret-bunq": Record<string, never>
  "steward.settings-kit.secret-configured": Record<string, never>
  "steward.settings-kit.secret-discord-client": Record<string, never>
  "steward.settings-kit.secret-google-drive": Record<string, never>
  "steward.settings-kit.secret-not-set": Record<string, never>
  "steward.settings-kit.secret-plane-backup": Record<string, never>
  "steward.settings-kit.secret-web-push": Record<string, never>
  "steward.settings-kit.section-appearance": Record<string, never>
  "steward.settings-kit.section-play": Record<string, never>
  "steward.settings-kit.section-rewards": Record<string, never>
  "steward.settings-kit.section-season": Record<string, never>
  "steward.settings-kit.section-service": Record<string, never>
  "steward.settings-kit.section-world": Record<string, never>
  "steward.settings-kit.spawn-exception-fallback": Record<string, never>
  "steward.settings-kit.spawn-marker": Record<string, never>
  "steward.settings-kit.steward-agent": Record<string, never>
  "steward.settings-kit.steward-avatars": Record<string, never>
  "steward.settings-kit.steward-discord": Record<string, never>
  "steward.settings-kit.steward-google-drive": Record<string, never>
  "steward.settings-kit.steward-runtime": Record<string, never>
  "steward.settings-kit.steward-updates": Record<string, never>
  "steward.settings-kit.steward-updates-at-placeholder": Record<string, never>
  "steward.settings-kit.steward-updates-disabled": Record<string, never>
  "steward.settings-kit.steward-updates-no-day": Record<string, never>
  "steward.settings-kit.steward-web-keys": Record<string, never>
  "steward.settings-kit.steward-web-push": Record<string, never>
  "steward.settings-kit.suggestions": Record<string, never>
  "steward.settings-kit.topic-alerts": Record<string, never>
  "steward.settings-kit.topic-appearance": Record<string, never>
  "steward.settings-kit.topic-awards": Record<string, never>
  "steward.settings-kit.topic-backup-policy": Record<string, never>
  "steward.settings-kit.topic-border": Record<string, never>
  "steward.settings-kit.topic-discord-access": Record<string, never>
  "steward.settings-kit.topic-discord-onboarding": Record<string, never>
  "steward.settings-kit.topic-duels": Record<string, never>
  "steward.settings-kit.topic-gameplay": Record<string, never>
  "steward.settings-kit.topic-hunger-games": Record<string, never>
  "steward.settings-kit.topic-languages": Record<string, never>
  "steward.settings-kit.topic-limbo": Record<string, never>
  "steward.settings-kit.topic-milestones": Record<string, never>
  "steward.settings-kit.topic-nametags": Record<string, never>
  "steward.settings-kit.topic-prestige": Record<string, never>
  "steward.settings-kit.topic-proxy-gate": Record<string, never>
  "steward.settings-kit.topic-season": Record<string, never>
  "steward.settings-kit.topic-spawn": Record<string, never>
  "steward.settings-kit.topic-steward-agent": Record<string, never>
  "steward.settings-kit.topic-steward-web": Record<string, never>
  "steward.settings-kit.topic-wheel": Record<string, never>
  "steward.settings-kit.topic-worlds": Record<string, never>
  "steward.settings-kit.unfinished-entry": Record<string, never>
  "steward.settings-kit.unit-aura": Record<string, never>
  "steward.settings-kit.unit-blocks": Record<string, never>
  "steward.settings-kit.unit-blocks-per-hour": Record<string, never>
  "steward.settings-kit.unit-blocks-per-second": Record<string, never>
  "steward.settings-kit.unit-blocks-per-second-squared": Record<string, never>
  "steward.settings-kit.unit-chunks": Record<string, never>
  "steward.settings-kit.unit-days": {
    count: Arg["number"]
  }
  "steward.settings-kit.unit-degrees": Record<string, never>
  "steward.settings-kit.unit-euros": Record<string, never>
  "steward.settings-kit.unit-hours": {
    count: Arg["number"]
  }
  "steward.settings-kit.unit-minutes": Record<string, never>
  "steward.settings-kit.unit-months": {
    count: Arg["number"]
  }
  "steward.settings-kit.unit-percent": Record<string, never>
  "steward.settings-kit.unit-seconds": Record<string, never>
  "steward.settings-kit.unit-ticks": Record<string, never>
  "steward.settings-kit.unit-weeks": {
    count: Arg["number"]
  }
  "steward.settings-kit.unsaved-change": Record<string, never>
  "steward.settings-kit.use-latest": Record<string, never>
  "steward.settings-kit.wheel-add-block": Record<string, never>
  "steward.settings-kit.wheel-block-numbered": {
    index: Arg["number"]
  }
  "steward.settings-kit.wheel-new-prize": Record<string, never>
  "steward.settings-kit.wheel-no-blocks": Record<string, never>
  "steward.settings-kit.wheel-no-prizes": Record<string, never>
  "steward.settings-kit.wheel-prize-fallback": Record<string, never>
  "steward.settings.add": Record<string, never>
  "steward.settings.add-country": Record<string, never>
  "steward.settings.add-entry": Record<string, never>
  "steward.settings.add-to": {
    what: Arg["text"]
  }
  "steward.settings.all": Record<string, never>
  "steward.settings.applies-after-restart": Record<string, never>
  "steward.settings.back-to-files": Record<string, never>
  "steward.settings.back-to-top": Record<string, never>
  "steward.settings.breach": {
    setting: Arg["text"]
    rule: Arg["choice"]
    value: Arg["text"]
  }
  "steward.settings.changed": Record<string, never>
  "steward.settings.changed-count": {
    count: Arg["number"]
  }
  "steward.settings.choose-one": Record<string, never>
  "steward.settings.choose-what": {
    what: Arg["text"]
  }
  "steward.settings.clear-choice": Record<string, never>
  "steward.settings.clear-search": Record<string, never>
  "steward.settings.details-for": {
    name: Arg["text"]
  }
  "steward.settings.env-override": Record<string, never>
  "steward.settings.env-override-saved": {
    variable: Arg["text"]
    saved: Arg["text"]
  }
  "steward.settings.env-override-saved-tip": {
    variable: Arg["text"]
    saved: Arg["text"]
  }
  "steward.settings.env-override-tip": Record<string, never>
  "steward.settings.env-override-var": {
    variable: Arg["text"]
  }
  "steward.settings.env-override-var-tip": {
    variable: Arg["text"]
  }
  "steward.settings.env-pinned-count": {
    count: Arg["number"]
  }
  "steward.settings.env-short": Record<string, never>
  "steward.settings.every-tag": Record<string, never>
  "steward.settings.file-saved": {
    file: Arg["text"]
  }
  "steward.settings.files": Record<string, never>
  "steward.settings.filters": Record<string, never>
  "steward.settings.invalid-colour": Record<string, never>
  "steward.settings.invalid-euros": Record<string, never>
  "steward.settings.invalid-time": Record<string, never>
  "steward.settings.line-wrap": Record<string, never>
  "steward.settings.no-colour": Record<string, never>
  "steward.settings.no-files": Record<string, never>
  "steward.settings.no-game-data": Record<string, never>
  "steward.settings.no-match": Record<string, never>
  "steward.settings.no-such-file": Record<string, never>
  "steward.settings.no-worlds": {
    service: Arg["text"]
  }
  "steward.settings.none": Record<string, never>
  "steward.settings.not-in-bundle": Record<string, never>
  "steward.settings.not-of-type": {
    expected: Arg["choice"]
  }
  "steward.settings.not-readable": Record<string, never>
  "steward.settings.pick-colour": Record<string, never>
  "steward.settings.pinned": {
    variable: Arg["text"]
  }
  "steward.settings.plugin-files": Record<string, never>
  "steward.settings.preview": {
    shown: Arg["choice"]
  }
  "steward.settings.preview-on": Record<string, never>
  "steward.settings.read-only": Record<string, never>
  "steward.settings.reference-registry": {
    registry: Arg["choice"]
  }
  "steward.settings.refused": {
    problem: Arg["text"]
  }
  "steward.settings.reset-to-packaged": Record<string, never>
  "steward.settings.search": Record<string, never>
  "steward.settings.search-in": {
    what: Arg["text"]
  }
  "steward.settings.settings-saved": {
    count: Arg["number"]
  }
  "steward.settings.syntax-error": Record<string, never>
  "steward.settings.syntax-errors": {
    count: Arg["number"]
  }
  "steward.settings.tag": Record<string, never>
  "steward.settings.texts-saved": {
    count: Arg["number"]
  }
  "steward.settings.undo": Record<string, never>
  "steward.settings.unknown-reference": {
    id: Arg["text"]
    registry: Arg["text"]
  }
  "steward.shell.account": Record<string, never>
  "steward.shell.account-of": {
    name: Arg["text"]
  }
  "steward.shell.changed-settings": Record<string, never>
  "steward.shell.close-navigation": Record<string, never>
  "steward.shell.command-palette": Record<string, never>
  "steward.shell.environment-settings": Record<string, never>
  "steward.shell.expand-navigation": Record<string, never>
  "steward.shell.first-list-page": Record<string, never>
  "steward.shell.gate": Record<string, never>
  "steward.shell.go-to": {
    page: Arg["text"]
  }
  "steward.shell.jump": Record<string, never>
  "steward.shell.list-move": Record<string, never>
  "steward.shell.list-open": Record<string, never>
  "steward.shell.list-search": Record<string, never>
  "steward.shell.navigation": Record<string, never>
  "steward.shell.note": {
    page: Arg["choice"]
  }
  "steward.shell.nothing-found": Record<string, never>
  "steward.shell.page": {
    page: Arg["choice"]
  }
  "steward.shell.pages": Record<string, never>
  "steward.shell.run-hit": {
    run: Arg["number"]
    kind: Arg["text"]
  }
  "steward.shell.run-when": {
    status: Arg["text"]
    requested: Arg["instant"]
  }
  "steward.shell.runs": Record<string, never>
  "steward.shell.search": Record<string, never>
  "steward.shell.search-label": Record<string, never>
  "steward.shell.search-pages": Record<string, never>
  "steward.shell.search-placeholder": Record<string, never>
  "steward.shell.service-note": {
    name: Arg["text"]
  }
  "steward.shell.settings": Record<string, never>
  "steward.shell.show-all-settings": {
    count: Arg["number"]
  }
  "steward.shell.sign-out": Record<string, never>
  "steward.shell.skip-to-content": Record<string, never>
  "steward.shell.steward": Record<string, never>
  "steward.shell.steward-overview": Record<string, never>
  "steward.shell.still-reading": Record<string, never>
  "steward.shell.stuck": Record<string, never>
  "steward.shell.toggle-sidebar": Record<string, never>
  "steward.shell.unknown": Record<string, never>
  "steward.shell.unsaved": {
    count: Arg["number"]
  }
  "steward.shell.unsaved-group": {
    count: Arg["number"]
  }
  "steward.shell.version": {
    version: Arg["text"]
  }
  "steward.shortcuts.description": Record<string, never>
  "steward.shortcuts.scope": {
    scope: Arg["choice"]
  }
  "steward.shortcuts.then": Record<string, never>
  "steward.shortcuts.title": Record<string, never>
  "steward.system.index": Record<string, never>
  "steward.system.index-all-owners": Record<string, never>
  "steward.system.index-all-services": Record<string, never>
  "steward.system.index-draft-badge": Record<string, never>
  "steward.system.index-empty": Record<string, never>
  "steward.system.index-env-var": {
    variable: Arg["text"]
  }
  "steward.system.index-field-count": {
    count: Arg["number"]
  }
  "steward.system.index-owner-filter": Record<string, never>
  "steward.system.index-owner-steward": Record<string, never>
  "steward.system.index-search": Record<string, never>
  "steward.system.index-service-filter": Record<string, never>
  "steward.system.index-state-all": Record<string, never>
  "steward.system.index-state-all-compact": Record<string, never>
  "steward.system.index-state-changed": Record<string, never>
  "steward.system.index-state-draft": Record<string, never>
  "steward.system.index-state-filter": Record<string, never>
  "steward.system.index-state-restart": Record<string, never>
  "steward.system.index-view-fields": Record<string, never>
  "steward.system.index-view-label": Record<string, never>
  "steward.system.index-view-topics": Record<string, never>
  "steward.system.pending": Record<string, never>
  "steward.system.service": Record<string, never>
  "steward.system.services": Record<string, never>
  "steward.system.settings": Record<string, never>
  "steward.table.sort-ascending": Record<string, never>
  "steward.table.sort-by": Record<string, never>
  "steward.table.sort-descending": Record<string, never>
  "steward.texts.add-parameter": Record<string, never>
  "steward.texts.block-announcement": {
    id: Arg["number"]
  }
  "steward.texts.block-announcement-template": {
    id: Arg["number"]
  }
  "steward.texts.block-breaks": {
    consumer: Arg["text"]
    language: Arg["text"]
    issue: Arg["text"]
  }
  "steward.texts.block-broken": {
    issue: Arg["text"]
  }
  "steward.texts.block-checking": Record<string, never>
  "steward.texts.block-delete": Record<string, never>
  "steward.texts.block-delete-confirm": {
    block: Arg["text"]
  }
  "steward.texts.block-delete-detail": Record<string, never>
  "steward.texts.block-deleted": {
    block: Arg["text"]
  }
  "steward.texts.block-english-required": Record<string, never>
  "steward.texts.block-impact": Record<string, never>
  "steward.texts.block-impact-after": Record<string, never>
  "steward.texts.block-impact-before": Record<string, never>
  "steward.texts.block-impact-none": Record<string, never>
  "steward.texts.block-in-use": {
    count: Arg["number"]
  }
  "steward.texts.block-key": Record<string, never>
  "steward.texts.block-key-invalid": Record<string, never>
  "steward.texts.block-missing-language": {
    language: Arg["text"]
  }
  "steward.texts.block-name": Record<string, never>
  "steward.texts.block-name-required": Record<string, never>
  "steward.texts.block-parameters": Record<string, never>
  "steward.texts.block-saved": {
    block: Arg["text"]
  }
  "steward.texts.checking": Record<string, never>
  "steward.texts.clear-filters": Record<string, never>
  "steward.texts.count": {
    count: Arg["number"]
  }
  "steward.texts.custom-block": Record<string, never>
  "steward.texts.editor": Record<string, never>
  "steward.texts.filters": Record<string, never>
  "steward.texts.group": {
    group: Arg["choice"]
  }
  "steward.texts.kind": {
    kind: Arg["choice"]
  }
  "steward.texts.kind-label": Record<string, never>
  "steward.texts.live-preview": Record<string, never>
  "steward.texts.new-block": Record<string, never>
  "steward.texts.none": Record<string, never>
  "steward.texts.none-open": Record<string, never>
  "steward.texts.open-block": Record<string, never>
  "steward.texts.open-list": Record<string, never>
  "steward.texts.parameter-example": Record<string, never>
  "steward.texts.parameter-kind": Record<string, never>
  "steward.texts.parameter-name": Record<string, never>
  "steward.texts.preview": Record<string, never>
  "steward.texts.resize-list": Record<string, never>
  "steward.texts.resize-preview": Record<string, never>
  "steward.texts.save-and-next": Record<string, never>
  "steward.texts.scope-all": Record<string, never>
  "steward.texts.scope-blocks": Record<string, never>
  "steward.texts.scope-texts": Record<string, never>
  "steward.texts.search": Record<string, never>
  "steward.texts.service": Record<string, never>
  "steward.texts.shortcut-back": Record<string, never>
  "steward.texts.shortcut-edit": Record<string, never>
  "steward.texts.shortcut-next": Record<string, never>
  "steward.texts.shortcut-previous": Record<string, never>
  "steward.texts.shortcut-save-next": Record<string, never>
  "steward.texts.shortcut-search": Record<string, never>
  "steward.texts.show-all": Record<string, never>
  "steward.texts.shown-in": Record<string, never>
  "steward.texts.status": {
    status: Arg["choice"]
  }
  "steward.texts.status-label": Record<string, never>
  "steward.texts.steward-scope": Record<string, never>
  "steward.texts.surface-label": Record<string, never>
  "steward.texts.used-in": Record<string, never>
  "steward.texts.uses-count": {
    count: Arg["number"]
  }
  "steward.updates.available": Record<string, never>
  "steward.updates.change": Record<string, never>
  "steward.updates.check-again": Record<string, never>
  "steward.updates.check-again-failed": Record<string, never>
  "steward.updates.check-incomplete-badge": Record<string, never>
  "steward.updates.check-incomplete-notice": Record<string, never>
  "steward.updates.check-warnings-badge": Record<string, never>
  "steward.updates.check-warnings-notice": Record<string, never>
  "steward.updates.checked": Record<string, never>
  "steward.updates.container-image": Record<string, never>
  "steward.updates.held-badge": Record<string, never>
  "steward.updates.held-count": {
    count: Arg["number"]
  }
  "steward.updates.held-down": Record<string, never>
  "steward.updates.image-could-not-check": Record<string, never>
  "steward.updates.image-update-available": Record<string, never>
  "steward.updates.incomplete": Record<string, never>
  "steward.updates.initiated-by": Record<string, never>
  "steward.updates.kind": Record<string, never>
  "steward.updates.last-successful-check": Record<string, never>
  "steward.updates.more-actions": Record<string, never>
  "steward.updates.next": Record<string, never>
  "steward.updates.no-eligible-updates": Record<string, never>
  "steward.updates.no-run": Record<string, never>
  "steward.updates.not-installed": Record<string, never>
  "steward.updates.not-scheduled": Record<string, never>
  "steward.updates.nothing": Record<string, never>
  "steward.updates.nothing-to-install": Record<string, never>
  "steward.updates.plugin": Record<string, never>
  "steward.updates.preview-unavailable": Record<string, never>
  "steward.updates.replacement-confirm-badge": Record<string, never>
  "steward.updates.resource-pack": Record<string, never>
  "steward.updates.restart-everything": Record<string, never>
  "steward.updates.result": Record<string, never>
  "steward.updates.run": Record<string, never>
  "steward.updates.service": Record<string, never>
  "steward.updates.sibling-failed": Record<string, never>
  "steward.updates.source-silent": Record<string, never>
  "steward.updates.state": Record<string, never>
  "steward.updates.status": Record<string, never>
  "steward.updates.status-unreadable": Record<string, never>
  "steward.updates.update-everything": Record<string, never>
  "steward.updates.when": Record<string, never>
  "steward.worlds.core-world": {
    name: Arg["text"]
  }
  "steward.worlds.no-other-worlds": Record<string, never>
  "steward.worlds.pack-missing": Record<string, never>
  "steward.worlds.pack-space": Record<string, never>
  "steward.worlds.packs-from": {
    date: Arg["text"]
  }
  "steward.worlds.packs-missing": {
    packs: Arg["text"]
  }
  "steward.worlds.packs-none": Record<string, never>
  "steward.worlds.packs-unavailable": Record<string, never>
  "steward.worlds.packs-unknown": Record<string, never>
  "steward.worlds.removed-in-use": {
    world: Arg["text"]
    count: Arg["number"]
    where: Arg["text"]
  }
  "steward.worlds.retry": Record<string, never>
  "steward.worlds.save-anyway": Record<string, never>
  "steward.worlds.save-missing-packs-body": {
    count: Arg["number"]
    packs: Arg["text"]
  }
  "steward.worlds.save-missing-packs-title": Record<string, never>
  "steward.worlds.world-name": Record<string, never>
  "steward.worlds.worlds-from": {
    date: Arg["text"]
  }
  "steward.worlds.worlds-unavailable": Record<string, never>
}
