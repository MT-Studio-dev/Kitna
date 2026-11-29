(function (root) {
  'use strict';
  const TOKEN = /^[A-Za-z0-9_-]{12,300}$/;
  function parseInvitation(input, expectedHost) {
    try {
      const uri = new URL(input);
      if (uri.protocol !== 'https:' || uri.hostname !== expectedHost.toLowerCase() || uri.username || uri.password || uri.port) return null;
      let kind, token;
      if (uri.pathname === '/invite/' || uri.pathname === '/invite/index.html') {
        if (uri.hash && !uri.search) {
          const parts = decodeURIComponent(uri.hash.slice(1)).split('/');
          if (parts.length !== 2) return null;
          [kind, token] = parts;
        } else if (!uri.hash) {
          if (uri.searchParams.getAll('kind').length !== 1 || uri.searchParams.getAll('token').length !== 1) return null;
          kind = uri.searchParams.get('kind'); token = uri.searchParams.get('token');
        } else return null;
      } else {
        const parts = uri.pathname.split('/').filter(Boolean).map(decodeURIComponent);
        if (parts.length !== 3 || parts[0] !== 'invite' || uri.search || uri.hash) return null;
        [, kind, token] = parts;
      }
      return ['group', 'friend'].includes(kind) && TOKEN.test(token) ? { kind, token } : null;
    } catch (_) { return null; }
  }
  function appLink(invitation, android, fallback) {
    const route = invitation.kind === 'group' ? 'join' : 'friend';
    const query = '?token=' + encodeURIComponent(invitation.token);
    return android
      ? 'intent://' + route + query + '#Intent;scheme=app.kitna;package=app.kitna;' + (fallback ? 'S.browser_fallback_url=' + encodeURIComponent(fallback) + ';' : '') + 'end'
      : 'app.kitna://' + route + query;
  }
  if (typeof module === 'object' && module.exports) module.exports = { parseInvitation, appLink };
  if (!root.document) return;
  const invitation = parseInvitation(root.location.href, root.location.hostname);
  const byId = id => root.document.getElementById(id);
  if (!invitation) { byId('message').textContent = 'This invitation link is incomplete. Ask your friend to share it again.'; return; }
  byId('title').textContent = invitation.kind === 'group' ? 'Join your group.' : 'Connect with a friend.';
  byId('message').textContent = 'Open Kitna to review your private invitation.';
  byId('invitation').hidden = false;
  const canonical = 'https://' + root.location.hostname + '/invite/#' + invitation.kind + '/' + invitation.token;
  byId('open').href = appLink(invitation, /Android/i.test(root.navigator.userAgent), canonical);
  byId('invitation-link').value = canonical;
  if (invitation.kind === 'group' && /^[2-9A-HJ-NP-Z-]{12,14}$/i.test(invitation.token)) {
    byId('group-code').hidden = false;
    byId('code').value = invitation.token.toUpperCase();
  }
  byId('copy').onclick = async function () {
    try { await root.navigator.clipboard.writeText(canonical); byId('status').textContent = 'Invitation link copied.'; }
    catch (_) { byId('invitation-link').focus(); byId('invitation-link').select(); byId('status').textContent = 'Select and copy the invitation link above.'; }
  };
})(globalThis);
