const { test } = require('node:test');
const assert = require('node:assert/strict');
const { parseInvitation, appLink } = require('./invite.js');
const host = 'mt-studio-dev.github.io', token = 'ab'.repeat(32);
test('static HTTPS fragments support group and friend without sending secrets to hosting', () => {
  for (const kind of ['group','friend']) {
    const url = new URL(`https://${host}/invite/#${kind}/${token}`);
    assert.deepEqual(parseInvitation(url.href,host),{kind,token});
    assert.equal(url.pathname,'/invite/'); assert.equal(url.search,'');
    assert.match(appLink({kind,token},true),/;package=app\.kitna;end$/);
  }
});
test('legacy paths and static-page query fallback preserve invitation values', () => {
  assert.deepEqual(parseInvitation(`https://${host}/invite/group/${token}`,host),{kind:'group',token});
  assert.deepEqual(parseInvitation(`https://${host}/invite/?kind=friend&token=${token}`,host),{kind:'friend',token});
  assert.equal(appLink({kind:'group',token},false),`app.kitna://join?token=${token}`);
});
test('foreign hosts, ambiguous parameters, credentials and malformed tokens are rejected', () => {
  for (const url of [`https://evil.example/invite/#group/${token}`,`http://${host}/invite/#group/${token}`,`https://user@${host}/invite/#group/${token}`,`https://${host}:8443/invite/#group/${token}`,`https://${host}/invite/#group/short`,`https://${host}/invite/#unknown/${token}`,`https://${host}/invite/#group/${token}/extra`,`https://${host}/invite/?kind=group&token=${token}#friend/${token}`,`https://${host}/invite/?kind=group&token=${token}&token=${token}`]) assert.equal(parseInvitation(url,host),null,url);
});
