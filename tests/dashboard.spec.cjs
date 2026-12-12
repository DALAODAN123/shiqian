const assert = require('node:assert/strict');
const { before, after, test } = require('node:test');
const path = require('node:path');
const { homedir } = require('node:os');
const runtime = path.join(homedir(), '.cache/codex-runtimes/codex-primary-runtime/dependencies/node');
const { chromium } = require(require.resolve('playwright', { paths: [__dirname, runtime] }));
const source = path.resolve(__dirname, '../app/src/main/assets');
let browser;
before(async () => { browser = await chromium.launch({ channel: 'chrome', headless: true }); });
after(async () => { await browser?.close(); });

async function dashboard(t, width = 390) {
  const page = await browser.newPage({ viewport: { width, height: 820 }, isMobile: true, hasTouch: true });
  t.after(() => page.close());
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  t.after(() => assert.deepEqual(errors, []));
  await page.route('**/*', route => {
    const url = new URL(route.request().url());
    if (url.host !== 'appassets.androidplatform.net' || !/^\/(index.html|art.js|style.css|dashboard.js)$/.test(url.pathname)) {
      return route.abort();
    }
    return route.fulfill({ path: path.join(source, url.pathname) });
  });
  await page.context().setOffline(true);
  await page.addInitScript(() => {
    window.requests = [];
    window.pending = [];
    window.Shiqian = {
      start(payload) {
        const task = JSON.parse(payload);
        window.requests.push(task);
        window.pending.push(task.id);
      },
      cancel: () => { window.pending = []; },
      reveal: id => { window.revealed = id; }
    };
  });
  await page.clock.setFixedTime(new Date('2026-12-12T15:59:00Z'));
  await page.goto('https://appassets.androidplatform.net/index.html');
  return page;
}
const reply = (page, result, id) => page.evaluate(({ result, id }) => {
  const request = id ?? window.pending[0];
  window.pending = window.pending.filter(n => n !== request);
  window.siteResult(request, result);
}, { result, id });
const calls = page => page.evaluate(() => window.requests);
const midnight = page => page.clock.setFixedTime(new Date('2026-12-12T16:01:00Z'));
const foreground = page => page.evaluate(() => window.onForeground());

const alternate = 'https://ps.air-outer.com/login';
const original = 'https://agentrouter.org/login';

test('手填两个域名的首页、控制台和旧按钮文字都能查额并看到重登设置', async t => {
  const page = await dashboard(t);
  for (const address of ['https://agentrouter.org/', 'https://agentrouter.org/login/', 'https://ps.air-outer.com/',
    'https://ps.air-outer.com/console', 'https://ps.air-outer.com/console/topup', alternate]) {
    await page.evaluate(url => {
      Object.assign(data.sites[5], { url, name: '我的 AR', label: '登录' });
      persist();
    }, address);
    await page.reload();
    const login = new URL(address).origin + '/login';
    assert.equal(await page.locator('#rows .agent-setup').count(), 1);
    await page.evaluate(() => {
      window.Shiqian.configureAgent = page => { window.destination = page; };
    });
    await page.click('#rows .agent-setup');
    assert.equal(await page.evaluate(() => window.destination), login);
    await page.click('#balances');
    const item = page.locator('.balance-item').filter({hasText: '我的 AR'});
    assert.equal(await item.count(), 1);
    assert.match(await item.textContent(), /重登设置/);
    await item.locator('.balance-refresh').click();
    const task = (await calls(page))[0];
    assert.equal(task.url, login);
    assert.equal(task.mode, 'balance');
    assert.equal(task.autoLogin, false);
    assert.equal(task.checkOnly, true);
    assert.equal(task.label, '');
    await page.evaluate(() => window.siteResult(window.pending.shift(), 'balance', '', { total: 81.5, unit: '$' }));
    assert.equal(await item.locator('.balance-value').textContent(), '$81.50');
    assert.equal(await page.evaluate(() => data.sites[5].url), address);
    await page.click('#close');
  }
});

test('两个地址同时存在时只对已选择的域名重登，另一地址可独立查询', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.evaluate(() => {
    data.sites.push(newSite({ name: '备用 AR', url: 'https://ps.air-outer.com/' }));
    persist();
    render();
  });
  assert.equal(await page.locator('.agent-item').count(), 2);
  assert.deepEqual(await page.evaluate(() => data.sites.filter(canRelogin).map(s => s.url)), [original]);
  await page.locator('.agent-setup').last().click();
  assert.equal(await page.evaluate(() => window.boundUrl), alternate);
  await page.click('#batch');
  for (let i=0; i<6; ++i) await reply(page, 'done');
  const tasks = await calls(page);
  assert.deepEqual(tasks.filter(s => s.autoLogin).map(s => s.url), [alternate]);
  assert.equal(tasks.some(s=>s.url===original), false);
  await reply(page, 'done');
  await page.click('#close');
  await page.click('#balances');
  assert.equal(await page.locator('.balance-setup').count(), 2);
});

test('切换地址清除旧登录资料和旧余额，保留记录，备用地址需另行开启', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.evaluate(() => {
    record(data.sites[5], 'done', 'agent');
    saveBalance(data.sites[5], {total:18,unit:'$'}, 'balance');
    render();
  });
  await page.click('[aria-label="管理AgentRouter"]');
  await page.getByText('选择 AgentRouter 地址', {exact:true}).click();
  await page.getByText('ps.air-outer.com', {exact:true}).click();
  assert.match(await page.textContent('#body'), /自动重登设置将被删除/);
  await page.getByText('确认切换', {exact:true}).click();
  assert.equal(await page.evaluate(() => window.enrollment), 'off');
  assert.equal(await page.evaluate(() => data.sites[5].url),alternate);
  assert.equal(await page.locator('.agent-item .quota-caption').count(),0);
  assert.equal(await page.textContent('#count'),'1');
  assert.equal(await page.evaluate(() => data.history[0].url),original);
  await page.click('.agent-quota');
  assert.deepEqual((await calls(page)).map(t => [t.mode,t.url,t.autoLogin]),[['balanceView',alternate,false]]);
});

test('已移除的站点可在额度页恢复，仿冒域名、其他端口和 HTTP 不出现原生设置', async t => {
  const page = await dashboard(t);
  await page.evaluate(() => {
    data.sites = ['https://ps.air-outer.com.example.org/', 'https://agentrouter.org:4433/', 'http://ps.air-outer.com/',
      'https://agentrouter.org@example.test/'].map((url, i) => newSite({name:'Test'+i,url}));
    render();
  });
  assert.equal(await page.locator('.agent-setup').count(),0);
  await page.click('#balances');
  assert.equal(await page.locator('.balance-item').count(),0);
  await page.getByText('添加 AgentRouter', {exact:true}).click();
  await page.locator('#body').getByText('ps.air-outer.com', {exact:true}).click();
  assert.equal(await page.locator('.agent-setup').count(),1);
  assert.equal(await page.evaluate(()=>data.sites.at(-1).url),alternate);
});

test('备用地址首页和额度页可以直接设置，窄屏不溢出', async t => {
  const page = await dashboard(t);
  await page.evaluate(url => {
    data.sites[5].url=url;
    data.sites.forEach((site,i)=>{
      if (i!==5) site.joined=true;
      saveBalance(site,{total:[351.5,14,1200,180,19,88.63,253][i],unit:'$'},'balance');
    });
    render();
  }, alternate);
  for (const width of [320,390]) {
    await page.setViewportSize({width,height:820});
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width);
    if (process.env.SHIQIAN_PREVIEW) await page.screenshot({ path:path.join(process.env.SHIQIAN_PREVIEW,'agent-'+width+'.png'),fullPage:true });
    await page.click('#balances');
    assert.equal(await page.evaluate(()=>document.querySelector('#body').scrollWidth <= document.querySelector('#body').clientWidth),true);
    if (process.env.SHIQIAN_PREVIEW) await page.screenshot({path:path.join(process.env.SHIQIAN_PREVIEW,'quota-'+width+'.png')});
    await page.click('#close');
  }
});

test('升级时复用手动添加并带句号的 ChatflowsAI，保留名称和记录，主动移除后不再自动添加', async t => {
  const page = await dashboard(t);
  await page.evaluate(() => {
    delete data.flowMigrated;
    const flow = data.sites.pop();
    flow.name = '我的 Chatflows';
    flow.url += '%E3%80%82';
    flow.label = '签到领取 50 额度';
    data.sites.push(flow);
    data.history.push({name:flow.name, day:'2026-12-12', time:'08:00', url:flow.url, result:'done'});
    flow.signed = '2026-12-12';
    flow.outcome = 'done';
    persist();
  });
  await page.reload();
  assert.equal(await page.textContent('#total'), '7');
  const stored = await page.evaluate(() => JSON.parse(localStorage.getItem('shiqian.v1')));
  assert.equal(stored.sites[6].name, '我的 Chatflows');
  assert.equal(stored.sites[6].url, 'https://ai.chatflowsai.com/custom/daily-checkin');
  assert.equal(stored.history[0].url, stored.sites[6].url);
  assert.equal(stored.sites[6].signed, '2026-12-11');
  assert.equal(stored.sites[6].label, '');
  await page.locator('.more').last().click();
  await page.getByText('移除站点').click();
  await page.click('#body .primary');
  await page.reload();
  assert.equal(await page.textContent('#total'), '6');
  await page.click('#add');
  await page.getByText('ChatflowsAI', {exact:true}).click();
  assert.equal(await page.textContent('#total'), '7');
});

test('ChatflowsAI 北京时间中午重置，首开不会在午夜重签，午后只跑新周期', async t => {
  const page = await dashboard(t);
  await page.evaluate(() => { record(data.sites[6], 'done', 'api'); render(); });
  await page.click('#auto');
  await midnight(page);
  await foreground(page);
  assert.equal(await page.textContent('#count'), '1');
  assert.equal((await calls(page)).length, 0);
  await page.clock.setFixedTime(new Date('2026-12-13T03:59:59Z'));
  await foreground(page);
  assert.equal((await calls(page)).length, 0);
  await page.clock.setFixedTime(new Date('2026-12-13T04:00:00Z'));
  await foreground(page);
  assert.equal(await page.textContent('#count'), '0');
  assert.deepEqual((await calls(page)).map(t=>t.name), ['ChatflowsAI']);
  await reply(page, 'done');
  await page.click('#close');
  await foreground(page);
  assert.equal((await calls(page)).length, 1);
  assert.equal(await page.textContent('#count'), '1');
});

test('额度刷新独立于签到和自动登录，零余额、两类额度、上次时间、隐藏开关均可用', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.evaluate(() => { window.scrollTo(0,0); document.querySelector('#toast').hidden=true; });
  await page.click('#balances');
  await page.getByText('刷新全部额度').click();
  assert.equal((await calls(page)).length, 3);
  await page.evaluate(() => {
    for (const total of [480, 0, 2130.1, 158.5, 63, 84.21, 416.57]) {
      const id = window.pending.shift();
      if (window.siteSubmitted(id, 'api')) throw new Error('unexpected reserve');
      window.siteResult(id, 'balance', '', {total, unit:'$', permanent:35, note:'not-for-storage'});
    }
  });
  const tasks = await calls(page);
  assert.equal(tasks.length, 7);
  assert.ok(tasks.every(t=>t.mode === 'balance' && t.checkOnly && !t.autoLogin));
  assert.equal(await page.textContent('#count'), '0');
  assert.equal(await page.locator('.balance-item').count(), 7);
  assert.equal(await page.locator('.balance-value').nth(1).textContent(), '$0.00');
  assert.equal(await page.locator('.split-credit').textContent(), '每日 $123.50 · 永久 $35.00');
  assert.match(await page.textContent('#body'), /23:59/);
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('shiqian.v1')));
  assert.equal(saved.history.length, 0);
  assert.equal(saved.sites[0].balance.note, undefined);
  assert.equal(saved.sites[0].submittedDay, undefined);
  if (process.env.SHIQIAN_PREVIEW) {
    await page.screenshot({ path: path.join(process.env.SHIQIAN_PREVIEW, 'balances.png') });
  }
  await page.setViewportSize({width:320,height:640});
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth),320);
  assert.ok(await page.evaluate(() => document.querySelector('.balance-dock button').getBoundingClientRect().bottom <= innerHeight));
  await page.setViewportSize({width:390,height:820});
  await page.getByText('隐藏金额').click();
  assert.doesNotMatch(await page.textContent('#body'), /\$416/);
  await page.click('#close');
  await page.reload();
  assert.equal(await page.locator('.quota-caption').count(), 0);
  await page.click('#balances');
  await page.getByText('显示金额').click();
  await page.click('#close');
  assert.equal(await page.locator('.quota-caption').count(), 7);
  if (process.env.SHIQIAN_PREVIEW) {
    await page.screenshot({ path: path.join(process.env.SHIQIAN_PREVIEW, 'overview.png'), fullPage: true });
  }
  await page.click('#balances');
  await page.click('[aria-label="刷新额度ChatflowsAI"]');
  await reply(page, 'network');
  assert.match(await page.locator('.balance-item').last().textContent(), /连接失败.*上次/);
  await page.click('[aria-label="刷新额度ChatflowsAI"]');
  await reply(page, 'login');
  assert.equal(await page.locator('.balance-value').last().textContent(), '—');
  await page.click('[aria-label="登录或验证ChatflowsAI"]');
  assert.equal((await calls(page)).at(-1).mode, 'balanceView');
  await reply(page, 'skip');
  assert.equal(await page.textContent('#count'), '0');
});

test('读余额过程中停止不会丢失已经确认的签到，也不会接收迟到结果', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  const [first] = await calls(page);
  await page.evaluate(id => {
    window.siteSubmitted(id, 'api');
    window.siteConfirmed(id, 'done', 'api');
  }, first.id);
  await page.click('#cancel');
  await page.evaluate(id => window.siteResult(id, 'balance', '', {total:123,unit:'$'}), first.id);
  await page.reload();
  assert.equal(await page.textContent('#count'), '1');
  assert.equal(await page.locator('.quota-caption').count(), 0);
  await page.click('#batch');
  assert.ok((await calls(page)).every(r=>r.name !== '星驰公益'));
});

async function enableAgent(page) {
  await page.evaluate(() => {
    window.enrollment = 'off';
    window.Shiqian.agentState = () => window.enrollment;
    window.Shiqian.agentPage = () => window.boundUrl;
    window.Shiqian.configureAgent = url => { window.boundUrl = url; window.enrollment = 'ready'; window.accountChanged(url); };
    window.Shiqian.forgetAgent = url => {
      if (window.boundUrl !== url) return false;
      window.enrollment = 'off';
      return true;
    };
  });
  await page.click('[aria-label="管理AgentRouter"]');
  await page.getByText('开启自动重登', { exact: true }).click();
}

test('本机开通后七站均进入一键队列，接口、网页和登录回执分开展示', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.click('#batch');
  await page.evaluate(() => {
    const results = [['done','api'], ['done','web'], ['done','api'], ['full','api'], ['visited','']];
    for (const [result, method] of results) window.siteResult(window.pending.shift(), result, method);
  });
  const tasks = await calls(page);
  assert.equal(tasks.length, 7);
  assert.deepEqual(tasks.filter(s => s.autoLogin).map(s => s.name), ['AgentRouter']);
  assert.deepEqual(Object.keys(tasks[5]).sort(), ['autoLogin','checkOnly','id','label','mode','name','url']);
  await page.evaluate(() => {
    window.enrollment = 'used';
    window.siteResult(window.pending.shift(), 'loggedIn', 'agent');
    window.siteResult(window.pending.shift(), 'done', 'api');
  });
  assert.equal(await page.textContent('#count'), '6');
  assert.deepEqual(await page.locator('.resolved .good').allTextContents(),
    ['接口 · 已签到', '网页 · 已签到', '接口 · 已签到', '已访问 · 补贴待确认', '已重登 · 奖励待确认', '接口 · 已签到']);
  if (process.env.SHIQIAN_PREVIEW) await page.screenshot({ path: path.join(process.env.SHIQIAN_PREVIEW, 'direct-results.png') });
  await page.click('#close');
  await page.click('#history');
  assert.match(await page.textContent('#body'), /网页 · 已签到/);
  await page.click('#close');
  await page.click('#batch');
  assert.equal((await calls(page)).length, 8);
  assert.equal((await calls(page)).at(-1).name, 'OpenMinds');
});

test('单站重登按钮仅在启用后运行，遇到本人验证前不推定到账', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.locator('.badge').nth(5).click();
  const tasks = await calls(page);
  assert.equal(tasks.length, 1);
  assert.equal(tasks[0].autoLogin, true);
  await page.evaluate(() => {
    window.enrollment = 'used';
    window.siteResult(window.pending.shift(), 'done', 'agent');
  });
  assert.equal(await page.textContent('.resolved .good'), '自动重登 · 已签到');
  assert.equal(await page.textContent('#count'), '1');
  await page.click('#close');
  await page.locator('.badge').nth(5).click();
  assert.equal((await calls(page)).at(-1).autoLogin, false);
});

test('重登遇验证时当天不再自动尝试，依次处理时只显示网页登录', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.click('#batch');
  for (let i = 0; i < 5; i++) await reply(page, 'done');
  await reply(page, 'verify');
  await reply(page, 'done');
  assert.deepEqual(await page.locator('.result-row small').allTextContents(), ['需验证']);
  await page.click('#close');
  await page.click('#batch');
  assert.equal((await calls(page)).length, 7);
  await page.locator('.result-row').click();
  const task = (await calls(page)).at(-1);
  assert.equal(task.mode, 'assist');
  assert.equal(task.autoLogin, false);
});

test('首开签到包含已设置的重登账号，拒绝登录后暂停并提供更新入口', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.locator('#auto').check({force:true});
  await midnight(page);
  await foreground(page);
  assert.deepEqual((await calls(page)).map(t => [t.name, t.mode, t.autoLogin]), [['AgentRouter','auto',true]]);
  await page.evaluate(() => { window.enrollment = 'blocked'; });
  await reply(page, 'accountError');
  assert.match(await page.textContent('#body'), /更新 AgentRouter 重登账号/);
  await page.click('#close');
  await page.click('#batch');
  for (let i = 0; i < 6; i++) await reply(page, 'done');
  assert.equal((await calls(page)).filter(t => t.autoLogin).length, 1);
});

test('更改重登网址会清除本机设置，自定义站点不继承重登', async t => {
  const page = await dashboard(t);
  await enableAgent(page);
  await page.click('[aria-label="管理AgentRouter"]');
  await page.getByText('编辑站点', {exact:true}).click();
  await page.locator('#body input').nth(1).fill('https://example.test/login');
  await page.locator('#body .primary').click();
  assert.equal(await page.evaluate(() => window.enrollment), 'off');
  await page.click('#batch');
  for (let i = 0; i < 7; i++) await reply(page, 'done');
  assert.ok((await calls(page)).every(task => !task.autoLogin));
});

test('接口提交前持久化必须成功，无回执或存储失败不允许再次提交', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  const saved = await page.evaluate(() => {
    const id = window.pending[0];
    const first = window.siteSubmitted(id, 'api');
    const duplicate = window.siteSubmitted(id, 'api');
    const original = Storage.prototype.setItem;
    Storage.prototype.setItem = () => { throw new Error('full'); };
    const failed = window.siteSubmitted(window.pending[1], 'api');
    Storage.prototype.setItem = original;
    return [first, duplicate, failed];
  });
  assert.deepEqual(saved, [true, false, false]);
  await page.click('#cancel');
  await page.reload();
  await page.click('#batch');
  assert.ok((await calls(page)).every(t => !['星驰公益','casa'].includes(t.name)));
});

test('一键并行处理，按回调对应站点，登录验证留到最后，单独处理后返回汇总', async t => {
  const page = await dashboard(t);
  assert.equal(await page.textContent('#count'), '0');
  await page.click('#batch');
  const [star, casa, omni] = await calls(page);
  assert.equal((await calls(page)).length, 3);
  await reply(page, 'verify', casa.id);
  await reply(page, 'done', omni.id);
  await reply(page, 'login', star.id);
  assert.equal(await page.isHidden('#shade'), true);
  assert.deepEqual((await calls(page)).map(r => r.name), ['星驰公益', 'casa', 'OmniAI', 'OpenMinds', 'freegg', 'ChatflowsAI']);
  assert.ok((await calls(page)).every(r => r.mode === 'batch'));
  await reply(page, 'done');
  await reply(page, 'visited');
  await reply(page, 'done');
  assert.equal(await page.textContent('#count'), '4');
  assert.deepEqual(await page.locator('.result-row strong').allTextContents(), ['星驰公益', 'casa', 'AgentRouter']);
  assert.deepEqual(await page.locator('.result-row small').allTextContents(), ['需登录', '需验证', '需重新登录']);
  assert.equal(await page.locator('.resolved').count(), 4);
  if (process.env.SHIQIAN_PREVIEW) {
    await page.screenshot({ path: path.join(process.env.SHIQIAN_PREVIEW, 'results.png') });
  }
  await page.getByText('验证并继续').click();
  assert.equal((await calls(page)).at(-1).mode, 'assist');
  assert.equal((await calls(page)).at(-1).name, 'casa');
  await reply(page, 'done');
  assert.equal(await page.locator('.result-row').count(), 2);
  await page.click('#close');
  await page.reload();
  assert.equal(await page.textContent('#pendingCount'), '2 个站点待处理');
  await page.click('#results');
  await page.click('#body .primary');
  assert.equal((await calls(page)).length, 1);
  assert.equal((await calls(page))[0].name, '星驰公益');
  await reply(page, 'done');
  assert.equal((await calls(page))[1].name, 'AgentRouter');
  await reply(page, 'relogin');
  assert.equal(await page.textContent('#count'), '7');
  assert.equal(await page.locator('.result-row').count(), 0);
  await page.click('#close');
  await page.click('#batch');
  assert.equal(await page.textContent('#sheetTitle'), '2026-12-12');
  await page.click('#close');
  assert.equal((await calls(page)).length, 2);
  await midnight(page);
  await foreground(page);
  assert.equal(await page.textContent('#count'), '1');
  assert.equal(await page.isHidden('#results'), true);
});

test('查看网页、停止后丢弃迟到和重复回调，提交未确认时避免二次点击', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  const [star, casa] = await calls(page);
  await page.locator('.badge.active').nth(1).click();
  assert.equal(await page.evaluate(() => window.revealed), casa.id);
  await page.evaluate(id => window.siteSubmitted(id), star.id);
  await page.click('#cancel');
  assert.equal((await calls(page)).length, 3);
  assert.equal(await page.isHidden('#running'), true);
  await page.click('#batch');
  await reply(page, 'done', casa.id);
  assert.equal(await page.textContent('#count'), '0');
  const newCasa = (await calls(page))[3];
  assert.equal(newCasa.name, 'casa');
  await reply(page, 'verify', newCasa.id);
  await reply(page, 'done', newCasa.id);
  for (const result of ['network', 'done', 'visited', 'done']) await reply(page, result);
  assert.equal((await calls(page)).length, 8);
  assert.equal(await page.textContent('#count'), '3');
  assert.deepEqual(await page.locator('.result-row small').allTextContents(), ['待确认', '需验证', '页面加载失败', '需重新登录']);
  await page.getByText('核对结果').click();
  assert.equal((await calls(page)).at(-1).mode, 'review');
  await reply(page, 'done');
  assert.equal(await page.textContent('#count'), '4');
});

test('首开每天一次，待确认站当日不再自动点击，次日重新检查', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  await reply(page, 'ready');
  await reply(page, 'login');
  for (let i = 0; i < 4; i++) await reply(page, 'login');
  await page.click('#close');
  await page.click('#auto');
  await page.reload();
  assert.equal((await calls(page)).length, 0);
  await midnight(page);
  await foreground(page);
  assert.equal((await calls(page)).length, 1);
  assert.equal((await calls(page))[0].mode, 'auto');
  await reply(page, 'unconfirmed');
  await page.click('#close');
  await foreground(page);
  assert.equal((await calls(page)).length, 1);
  await page.clock.setFixedTime(new Date('2026-12-13T16:00:00Z'));
  await foreground(page);
  assert.equal((await calls(page)).length, 2);
  assert.equal((await calls(page))[1].name, '星驰公益');
  await reply(page, 'login');
  assert.equal(await page.textContent('#count'), '0');
});

test('提交后才出现验证的站点进入清单，返回时只核对，批量重试跳过该站', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  const [star] = await calls(page);
  await page.evaluate(id => window.siteSubmitted(id), star.id);
  await reply(page, 'verify', star.id);
  for (const state of ['done', 'done', 'done', 'visited', 'done']) await reply(page, state);
  assert.deepEqual(await page.locator('.result-row small').allTextContents(), ['需验证', '需重新登录']);
  await page.click('#close');
  await page.reload();
  await page.click('#batch');
  assert.equal((await calls(page)).length, 0);
  await page.getByText('验证后核对').click();
  assert.equal((await calls(page))[0].checkOnly, true);
  await reply(page, 'done');
  assert.equal(await page.textContent('#count'), '6');
  await midnight(page);
  await foreground(page);
  assert.equal(await page.isHidden('#shade'), true);
  await page.click('#batch');
  assert.equal((await calls(page))[1].checkOnly, false);
});

test('1.0 存档保留当天提交、已签和自定义站，原生窗口打开失败继续下一个', async t => {
  const page = await dashboard(t);
  await page.evaluate(() => {
    data.sites[0].last = 'unconfirmed';
    data.history.push({ day: '2026-12-12', time: '13:50', url: data.sites[0].url,
      name: data.sites[0].name, result: 'unconfirmed' });
    Object.assign(data.sites[1], { signed: '2026-12-12', outcome: 'done', joined: true, last: 'done' });
    data.sites.push({ name: '我的站', joined: true, url: 'https://example.test/checkin', label: '每日签到' });
    persist();
  });
  await page.reload();
  await page.evaluate(() => {
    const original = window.Shiqian.start;
    window.Shiqian.start = payload => {
      if (JSON.parse(payload).name === 'OmniAI') throw new Error('start failed');
      original(payload);
    };
  });
  await page.click('#batch');
  assert.deepEqual((await calls(page)).map(r => r.name), ['OpenMinds', 'freegg', 'ChatflowsAI']);
  for (const status of ['done', 'visited', 'done', 'login']) await reply(page, status);
  assert.equal(await page.textContent('#count'), '4');
  assert.deepEqual(await page.locator('.result-row small').allTextContents(), ['待确认', '签到失败', '需重新登录', '需登录']);
  await page.click('#body .primary');
  assert.equal((await calls(page)).at(-1).name, 'AgentRouter');
  await reply(page, 'cancel');
  assert.equal(await page.isVisible('#shade'), true);
  assert.equal((await calls(page)).length, 5);
});

test('添加、验证同源与 URL、名称按文字显示、手动记录与撤销、移除', async t => {
  const page = await dashboard(t, 320);
  await page.click('#add');
  const fields = page.locator('#body input');
  await fields.nth(0).fill('<em>新站</em>');
  for (const bad of ['http://example.test/a', 'https://test@example.test/', 'https://example.test/?v=1', 'https://apikey.casa/another']) {
    await fields.nth(1).fill(bad);
    await page.click('#body .primary');
    assert.ok(await page.textContent('.error'));
  }
  await fields.nth(1).fill('example.test/checkin');
  await fields.nth(2).fill('每日签到');
  await page.click('#body .primary');
  assert.equal(await page.textContent('#total'), '8');
  assert.equal(await page.locator('#rows em').count(), 0);
  await page.locator('.identity').last().click();
  assert.equal((await calls(page))[0].url, 'https://example.test/checkin');
  assert.equal((await calls(page))[0].label, '每日签到');
  await reply(page, 'unknown');
  await page.locator('.more').last().click();
  await page.getByText('手动记录今日已签').click();
  await page.click('#body .primary');
  assert.equal(await page.textContent('#count'), '1');
  await page.locator('.more').last().click();
  await page.getByText('撤销今天的手动记录').click();
  assert.equal(await page.textContent('#count'), '0');
  await page.locator('.more').last().click();
  await page.getByText('移除站点').click();
  await page.click('#body .primary');
  assert.equal(await page.textContent('#total'), '7');
  await page.locator('.more').first().click();
  await page.getByText('移除站点').click();
  await page.click('#body .primary');
  await page.click('#add');
  await page.click('.template');
  assert.equal(await page.textContent('#total'), '7');
});

test('常见手机宽度下的主页和站点选择面板无横向溢出', async t => {
  const page = await dashboard(t);
  for (const width of [320, 360, 390, 430, 540]) {
    await page.setViewportSize({ width, height: 820 });
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width);
    if (process.env.SHIQIAN_PREVIEW) {
      await page.screenshot({ path: path.join(process.env.SHIQIAN_PREVIEW, 'home-' + width + '.png'), fullPage: true });
    }
    await page.click('#add');
    assert.equal(await page.locator('#body input').count(), 3);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width);
    await page.click('#close');
  }
});

test('满额允许当日再试，访问、重登和已领分开展示，首开不尝试第三方重登', async t => {
  const page = await dashboard(t);
  await page.click('#batch');
  for (const status of ['done', 'done', 'done', 'full', 'visited', 'done']) await reply(page, status);
  await page.locator('.result-row').filter({ hasText: 'AgentRouter' }).click();
  await reply(page, 'relogin');
  await page.click('#close');
  assert.equal(await page.textContent('#count'), '6');
  assert.equal(await page.locator('.item').nth(3).locator('small').textContent(), '余额已满');
  assert.equal(await page.locator('.item').nth(4).locator('.badge').textContent(), '已访问');
  assert.equal(await page.locator('.item').nth(5).locator('.badge').textContent(), '已重登');
  await page.click('#batch');
  assert.equal((await calls(page))[7].name, 'OpenMinds');
  await reply(page, 'done');
  await page.click('#close');
  await page.click('#auto');
  await midnight(page);
  await foreground(page);
  for (let i = 0; i < 5; i++) await reply(page, 'done');
  assert.equal((await calls(page)).length, 13);
  assert.equal(await page.textContent('#count'), '6');
  assert.equal(await page.isHidden('#running'), true);
});
