import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'vite';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';

test('account badges and editing permissions follow the session role', async () => {
  const vite = await createServer({
    server: { middlewareMode: true, hmr: false },
    appType: 'custom',
  });
  try {
    const { default: Settings, canEditThresholds } = await vite.ssrLoadModule(
      '/src/features/settings/Settings.jsx',
    );
    const { default: Editor } = await vite.ssrLoadModule('/src/features/settings/RuleEditor.jsx');
    const { fixtureThresholds } = await vite.ssrLoadModule('/src/fixtures/monitoring.js');
    assert.equal(canEditThresholds(null, false), false);
    assert.equal(canEditThresholds({ role: 'ADMIN' }, true), false);
    for (const role of ['VIEWER', 'ADMIN']) {
      const session = { role, username: 'example' };
      const html = renderToStaticMarkup(React.createElement(Settings, { session }));
      assert.ok(html.includes('badge ' + role.toLowerCase()));
      assert.ok(html.includes('Sign out'));
      const editor = renderToStaticMarkup(
        React.createElement(Editor, {
          session,
          rule: fixtureThresholds[0],
          readOnly: !canEditThresholds(session, false),
        }),
      );
      assert.equal(editor.includes('<fieldset disabled'), role === 'VIEWER');
    }
  } finally {
    await vite.close();
  }
});
