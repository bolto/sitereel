#!/usr/bin/env node
// Tests shared/assets/page_tools.js in headless Chrome. Needs only Node and Chrome:
//   node tools/test_page_tools.js              runs the tests
//   node tools/test_page_tools.js <url> [text] shows what is found on a live site, and searches it
'use strict';
const { spawn } = require('child_process');
const assert = require('assert');
const fs = require('fs');
const os = require('os');
const path = require('path');

const tools = fs.readFileSync(path.join(__dirname, '../shared/assets/page_tools.js'), 'utf8').trim();
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function withChrome(work) {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'page-tools-'));
  const chrome = spawn(process.env.CHROME || 'google-chrome',
    ['--headless=new', '--remote-debugging-pipe', '--no-first-run', '--window-size=412,900',
      `--user-data-dir=${profile}`, 'about:blank'],
    { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });
  const waiting = new Map();
  let nextId = 1, buffer = '';
  chrome.stdio[4].setEncoding('utf8').on('data', data => {
    buffer += data;
    const messages = buffer.split('\0');
    buffer = messages.pop();
    messages.map(JSON.parse).filter(m => waiting.has(m.id)).forEach(m => waiting.get(m.id)(m));
  });
  const send = (method, params, sessionId) => new Promise((resolve, reject) => {
    const id = nextId++;
    waiting.set(id, m => m.error ? reject(new Error(m.error.message)) : resolve(m.result));
    chrome.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
  });
  try {
    const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const run = async expression => {
      const { result, exceptionDetails } = await send('Runtime.evaluate', { expression, returnByValue: true }, sessionId);
      if (exceptionDetails) throw new Error(exceptionDetails.exception.description);
      return result.value;
    };
    await work({
      run,
      open: async (url, wait) => { await send('Page.navigate', { url }, sessionId); await sleep(wait); },
    });
  } finally {
    const closed = new Promise(resolve => chrome.on('close', resolve));
    chrome.kill();
    await closed;
    fs.rmdirSync(profile, { recursive: true });
  }
}

const outline = entries => entries.map(e => e.children.length ? [e.title, outline(e.children)] : e.title);

async function tests({ run, open }) {
  const server = require('http').createServer((request, response) => {
    response.setHeader('Content-Type', 'text/html; charset=utf-8');
    response.end(request.url.startsWith('/page') ? '<title>x</title><body></body>' : '');
  }).listen(0, '127.0.0.1');
  const origin = await new Promise(r => server.on('listening', () => r(`http://127.0.0.1:${server.address().port}`)));
  const page = async html => {
    await open(`${origin}/page`, 300);
    await run(`document.body.innerHTML = ${JSON.stringify(html)}`);
  };
  const menu = async selector => JSON.parse(await run(`${tools}.menu(${JSON.stringify(selector || null)})`));
  const read = async () => JSON.parse(await run(`${tools}.page()`));
  const cases = {
    'nested link menu': async () => {
      await page(`<header><div><a href="/"><img alt=""></a><a href="/home">Home</a></div><ul>
        <li><a href="/movie">电影</a><ul><li><a href="/movie/1">动作片</a></li><li><a href="/movie/2">喜剧片</a></li></ul></li>
        <li><a href="/tv">電視劇</a></li><li><a href="https://ads.example/">Ad</a></li></ul></header>
        <div class="mobile-menu"><a href="/tv">電視劇</a></div><main><a href="/v/1">A video</a></main>`);
      const found = await menu();
      assert.deepStrictEqual(outline(found), ['Home', ['电影', ['动作片', '喜剧片']], '電視劇']);
      assert.strictEqual(found[1].children[0].url, `${origin}/movie/1`);
    },
    'script-driven menu is clicked': async () => {
      await page(`<div class="nav-bar"><div class="item" style="cursor:pointer" onclick="window.hit='tv'"><span>TV</span></div>
        <div class="item" style="cursor:pointer" onclick="window.hit='film'"><span>Film</span></div></div>`);
      const found = await menu();
      assert.deepStrictEqual(outline(found), ['TV', 'Film']);
      assert.strictEqual(found[1].url, null);
      assert.strictEqual(await run(`${tools}.click(${found[1].index})`), true);
      assert.strictEqual(await run('window.hit'), 'film');
      assert.strictEqual(await run(`${tools}.click(99)`), false);
    },
    'hover menu in one clickable block': async () => {
      await page(`<div class="nav-left"><div class="item" style="cursor:pointer"><p>电影</p><div class="list"><span onclick="window.hit='m1'">动作片</span></div></div>
        <div class="item" style="cursor:pointer"><p>VIP</p><div class="list"><span onclick="window.hit='v1'">动作片</span><span>喜剧片</span></div></div></div>`);
      const found = await menu();
      assert.deepStrictEqual(outline(found), [['电影', ['动作片']], ['VIP', ['动作片', '喜剧片']]]);
      await run(`${tools}.click(${found[1].children[0].index})`);
      assert.strictEqual(await run('window.hit'), 'v1');
    },
    'menu and search inside a web component': async () => {
      await page('<div id="host"></div>');
      await run(`document.getElementById('host').attachShadow({mode:'open'}).innerHTML =
        '<nav><a href="/x">Films</a></nav><input type="search" onkeydown="window.q=this.value">'; 0`);
      assert.deepStrictEqual(outline(await menu()), ['Films']);
      assert.strictEqual(await run(`${tools}.search("abc", null)`), true);
      await sleep(300);
      assert.strictEqual(await run('window.q'), 'abc');
    },
    'menu selector override': async () => {
      await page('<nav><a href="/a">A</a></nav><div id="odd"><a href="/b">B</a></div>');
      assert.deepStrictEqual(outline(await menu('#odd')), ['B']);
    },
    'search form is submitted': async () => {
      await page(`<input name="email"><form action="/results" target="_blank"><input name="wd"><button>Go</button></form>`);
      assert.strictEqual(await run(`${tools}.search("电影 a&b", null)`), true);
      await sleep(600);
      assert.strictEqual(await run('location.pathname + location.search'), '/results?wd=%E7%94%B5%E5%BD%B1+a%26b');
    },
    'search without a form uses the button, once': async () => {
      await page(`<div class="top"><input placeholder="请输入搜索内容" onkeydown="window.n=(window.n||0)+1">
        <i class="icon-search" style="cursor:pointer" onclick="window.n=(window.n||0)+1;window.q=this.previousElementSibling.value"></i></div>`);
      assert.strictEqual(await run(`${tools}.search("繁體", null)`), true);
      await sleep(300);
      assert.strictEqual(await run('window.q + window.n'), '繁體1');
    },
    'search with neither presses Enter': async () => {
      await page(`<input type="search" onkeydown="if(event.keyCode===13)window.q=this.value">`);
      await run(`${tools}.search("abc", null)`);
      await sleep(300);
      assert.strictEqual(await run('window.q'), 'abc');
    },
    'video cards': async () => {
      await page(`<header><a href="/logo"><img src="/l.png" width="200" height="90" alt="Logo"></a></header><ul>
        <li><a href="/v/1" title="Play"><img src="data:," data-original="/1.jpg" width="150" height="90"></a><h4><a href="/v/1">电影一</a></h4><span>12:01</span></li>
        <li><a href="/v/2" title="Play"><img src="/2.jpg" alt="Second" width="150" height="90"></a></li>
        <li><video poster="/3.jpg" width="150" height="90"></video><a href="/v/3" title="Play">&nbsp;</a><p>Third</p></li>
        <li><a href="https://ads.example/"><img src="/ad.jpg" width="150" height="90" alt="Ad"></a></li>
        <li><a href="/tiny"><img src="/t.png" width="16" height="16" alt="Icon"></a></li></ul><a href="/list?p=2">下一页</a>`);
      const found = await read();
      assert.deepStrictEqual(found.videos, [['电影一', '/v/1', '/1.jpg'], ['Second', '/v/2', '/2.jpg'], ['Third', '/v/3', '/3.jpg']]
        .map(([title, url, image]) => ({ title, url: origin + url, image: origin + image, scripted: false })));
      assert.strictEqual(found.next, `${origin}/list?p=2`);
      assert.strictEqual(found.hasPlayer, false);
    },
    'video card made of web components': async () => {
      await page('<main><a href="/v/9" aria-label="Nested"><div id="host" style="width:150px;height:90px"></div></a></main>');
      await run(`document.getElementById('host').attachShadow({mode:'open'}).innerHTML =
        '<div><div><div><div><div><div><img src="/9.jpg"></div></div></div></div></div></div>'; 0`);
      assert.deepStrictEqual((await read()).videos, [{ title: 'Nested', url: `${origin}/v/9`, image: `${origin}/9.jpg`, scripted: false }]);
    },
    'video cards without links are clicked': async () => {
      await page(['电影一', '电影二'].map((name, i) => `<div style="cursor:pointer" onclick="window.hit='${i}'">
        <img src="${i ? 'data:,' : '/0.jpg'}" width="150" height="90" alt="png"><p>${name}</p></div>`).join('') + '<a href="/vip">VIP</a>');
      const found = (await read()).videos;
      assert.deepStrictEqual(found.map(v => [v.title, v.scripted, v.image]), [['电影一', true, `${origin}/0.jpg`], ['电影二', true, null]]);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(found[1].url)})`), true);
      assert.strictEqual(await run('window.hit'), '1');
    },
    'account and advert entries are not categories': async () => {
      await page('<nav><a href="/m">电影</a><a href="/l">立即登录</a><a href="/a">广告</a><a href="/s">Sign in</a><a href="/v">VIP蓝光影院</a></nav>');
      assert.deepStrictEqual(outline(await menu()), ['电影', 'VIP蓝光影院']);
    },
    'subtitle inside a heading is left out': async () => {
      await page(['沙丘2', '起义'].map((name, i) => `<div><a href="/v/${i}"><img src="/${i}.jpg" width="150" height="90"></a>
        <h4>${name} <p>Actor ${i}</p></h4></div>`).join(''));
      assert.deepStrictEqual((await read()).videos.map(v => v.title), ['沙丘2', '起义']);
    },
    'scrolls the panel that scrolls instead of the window': async () => {
      await page('<div id="side" style="height:500px;width:60px;overflow:auto"><p style="height:9000px"></p></div><div id="panel" style="position:fixed;inset:0;overflow-y:auto"><p style="height:5000px"></p></div>');
      await run(`${tools}.more()`);
      assert.strictEqual(await run('panel.scrollTop > 500 && side.scrollTop === 0'), true);
    },
    'menu that does not mark its entries': async () => {
      await page(`<div class="top-nav"><div><img alt=""></div><div>${['电影', '动漫', 'VIP影院', 'VIP', '我的'].map(t => `<div onclick="window.hit='${t}'">${t}</div>`).join('')}</div></div>`);
      const found = await menu();
      assert.deepStrictEqual(outline(found), ['电影', '动漫', 'VIP影院']);
      assert.strictEqual(await run(`${tools}.click(${found[1].index}, '电影')`), false);
      assert.strictEqual(await run(`${tools}.click(${found[1].index}, '动漫')`), true);
      assert.strictEqual(await run('window.hit'), '动漫');
    },
    'ranked list that does not mark its cards': async () => {
      await page('<img src="/banner.jpg" width="300" height="90">' + ['甲片', '乙片', '丙片'].map((t, i) => `<div class="item" onclick="window.hit='${t}'">
        <div><img src="/${i}.jpg" width="100" height="130"><b>8.${i}</b></div><div><b style="font-size:20px">${t}</b><span>${i}99点击量</span><p>大陆/国语</p></div></div>`).join(''));
      const found = (await read()).videos;
      assert.deepStrictEqual(found.map(v => [v.title, v.scripted, v.image]), ['甲片', '乙片', '丙片'].map((t, i) => [t, true, `${origin}/${i}.jpg`]));
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(found[2].url)})`), true);
      assert.strictEqual(await run('window.hit'), '丙片');
    },
    'video listed twice keeps its title': async () => {
      await page(['沙丘', '起义', '沙丘'].map((t, i) => `<div style="cursor:pointer"><img src="/${i}.jpg" width="100" height="130"><span>${i}47</span><h4>${t}</h4><p>Actor</p></div>`).join(''));
      assert.deepStrictEqual((await read()).videos.map(v => v.title), ['沙丘', '起义']);
    },
    'player that has no address yet': async () => {
      await page('<video width="320" height="180"></video><video src="" width="320" height="180"></video>');
      const found = await read();
      assert.deepStrictEqual([found.hasPlayer, found.media], [true, []]);
    },
    'video page with episodes': async () => {
      await page(`<h1>Show</h1><div><video width="320" height="180" src="/get?id=1"></video><button class="big-play" onclick="window.hit=1">Play it</button></div>
        <div><a href="/e/1">第1集</a><a href="/e/2">第2集</a></div><div class="pagination"><a href="/p/2">2</a><a href="/p/3">3</a></div>`);
      const found = await read();
      assert.deepStrictEqual([found.title, found.hasPlayer, found.media], ['Show', true, [`${origin}/get?id=1`]]);
      assert.deepStrictEqual(found.episodes.map(e => e.title), ['第1集', '第2集']);
      assert.strictEqual(await run(`${tools}.play()`), true);
      assert.strictEqual(await run('window.hit'), 1);
    },
    'episodes that are neither links nor marked': async () => {
      const list = Array.from({ length: 47 }, (_, i) => `第${String(47 - i).padStart(2, '0')}集`);
      await page(`<div class="levels"><div class="title">选集 <b>完结</b></div><div class="item">${list.map((t, i) =>
        `<div class="list${i ? '' : ' active'}" onclick="window.hit='${t}'">${i ? '' : '<img src="/on.png">'} ${t}</div>`).join('')}</div></div>
        <ul><li><span>10</span></li><li><span>9</span></li></ul><p><i>1</i><i>2</i><i>3</i></p>`);
      const found = await read();
      assert.deepStrictEqual(found.episodes.map(e => e.title), list);
      assert.deepStrictEqual([found.episodes[0].scripted, found.episode], [true, '第47集']);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(found.episodes[45].url)})`), true);
      assert.strictEqual(await run('window.hit'), '第02集');
    },
    'episodes that the page shows only in parts, when asked': async () => {
      // As on a site whose sheet uses the same elements for every part, and lists the parts out of order.
      await page(`<div class="levels"><div class="title">选集 <span id="more">更多<i></i></span></div><div class="item" id="short"></div></div><div id="sheet" class="sheet" style="display:none"></div>`);
      await run(`(() => {
        const name = n => '第' + String(n).padStart(2, '0') + '集', range = (a, b) => Array.from({ length: a - b + 1 }, (_, i) => a - i);
        window.hits = []; window.opens = 0;
        const fill = (box, list) => {
          while (box.children.length > list.length) box.lastChild.remove();
          while (box.children.length < list.length) box.append(document.createElement('div'));
          list.forEach((n, i) => { box.children[i].textContent = name(n); box.children[i].onclick = () => hits.push(name(n)); });
        };
        fill(short, range(206, 199)); short.firstChild.className = 'active';
        const parts = { '1-100': range(100, 1), '101-200': range(198, 101), '201-206': range(206, 199) };
        more.onclick = () => { window.opens++; window.open('/advert'); sheet.style.display = 'block'; if (sheet.children.length) return;
          sheet.innerHTML = '<i class="icon-cross" style="display:block;width:20px;height:20px"></i><div class="tabs"></div><div class="box"></div>';
          sheet.firstChild.onclick = () => { sheet.style.display = 'none'; };
          Object.keys(parts).forEach((title, i) => { const tab = document.createElement('div'); tab.textContent = title; tab.className = i ? '' : 'active';
            tab.onclick = () => setTimeout(() => { [...sheet.children[1].children].forEach(t => t.className = t === tab ? 'active' : ''); fill(sheet.children[2], parts[title]); short.firstChild.className = ''; sheet.children[2].firstChild.className = 'active'; }, 50);
            sheet.children[1].append(tab); });
          fill(sheet.children[2], parts['1-100']); };
      })()`);
      let found = await read();
      assert.deepStrictEqual([found.episodes.length, found.gathering], [8, true]);
      for (let i = 0; i < 30 && found.gathering; i++) { await sleep(100); found = await read(); }
      assert.strictEqual(found.gathering, false);
      assert.deepStrictEqual(found.episodes.map(e => e.title), Array.from({ length: 206 }, (_, i) => `第${String(206 - i).padStart(2, '0')}集`));
      assert.strictEqual(found.episode, '第206集');
      assert.deepStrictEqual(await run('[opens, sheet.style.display, hits.length]'), [1, 'none', 0]);
      for (const title of ['第150集', '第01集', '第206集']) {
        assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(found.episodes.find(e => e.title === title).url)})`), true);
        await sleep(400);
      }
      assert.deepStrictEqual(await run('hits'), ['第150集', '第01集', '第206集']);
      assert.strictEqual((await read()).episodes.length, 206);
    },
    'rest of the episodes opens in place': async () => {
      await page(`<div><h3>选集 <button onclick="for (let i = 4; i < 9; i++) list.insertAdjacentHTML('beforeend', '<li>第' + i + '集</li>'); this.remove()">展开全部</button></h3><ul id="list"><li>第1集</li><li>第2集</li><li>第3集</li></ul></div>`);
      let found = await read();
      for (let i = 0; i < 30 && found.gathering; i++) { await sleep(100); found = await read(); }
      assert.deepStrictEqual(found.episodes.map(e => e.title), [1, 2, 3, 4, 5, 6, 7, 8].map(n => `第${n}集`));
    },
    'more of something else is left alone': async () => {
      await page(`<div><h3>选集</h3><ul><li>第1集</li><li>第2集</li><li>第3集</li></ul></div><div><h3>热评 <span onclick="window.hit=1">更多</span></h3></div>
        <div><a href="/list">更多</a></div>`);
      for (let i = 0; i < 3; i++) { assert.strictEqual((await read()).gathering, false); await sleep(50); }
      assert.strictEqual(await run('window.hit'), undefined);
    },
    'episode with a badge, such as the newest one': async () => {
      const badge = '<img src="/new.png" width="9" height="7"><span class="news"><b>新</b></span>';
      const titles = async body => { await page(body); return (await read()).episodes.map(e => e.title); };
      const plain = [4, 3, 2, 1].map(n => `<div class="list" onclick="window.hit=${n}">${n === 4 ? badge : ''} 第${n}集</div>`).join('');
      assert.deepStrictEqual(await titles(`<div class="box"><div>选集 <b>更新至第4集</b></div><div>${plain}</div></div>`), ['第4集', '第3集', '第2集', '第1集']);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify((await read()).episodes[0].url)})`), true);
      assert.strictEqual(await run('window.hit'), 4);
      // The one to click is inside, beside the badge.
      assert.deepStrictEqual(await titles('<ul>' + [1, 2, 3].map(n => `<li>${n === 3 ? '<i>VIP</i>' : ''}<span onclick="window.hit=${n}">第${n}集</span></li>`).join('') + '</ul>'), ['第1集', '第2集', '第3集']);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify((await read()).episodes[2].url)})`), true);
      assert.strictEqual(await run('window.hit'), 3);
      assert.deepStrictEqual(await titles('<div><a href="/1">Episode 1</a> <a href="/2">Episode 2 <b>New</b></a></div>'), ['Episode 1', 'Episode 2']);
      assert.deepStrictEqual(await titles('<ul>' + [1, 2, 3, 4].map(n => `<li><span>第${n}集${n === 4 ? ' 预告' : ''}</span></li>`).join('') + '</ul>'), ['第1集', '第2集', '第3集']);
    },
    'numbered episodes under their heading': async () => {
      await page('<div class="box"><h3>选集</h3><ul><li><span>1</span></li><li><span>2</span></li><li><span>3</span></li></ul></div>');
      assert.deepStrictEqual((await read()).episodes.map(e => e.title), ['1', '2', '3']);
    },
    'full menu of headings with their entries': async () => {
      const groups = { 热门推荐: ['国内直播', '最新电影', '排行榜'], 电影: ['动作片', '喜剧片', '爱情片'], 连续剧: ['国产剧', '欧美剧', '短剧'], VIP影院: ['动作片', '喜剧片'] };
      await page(`<div class="top-nav" style="cursor:pointer"><span>首页</span><span>导航</span><span>影视</span><div class="nav_box">${Object.entries(groups).map(([h, l]) =>
        `<div class="nav-left"><div class="label">${h}</div>${l.map(t => `<div class="item" onclick="window.hit='${h}/${t}'">${t}</div>`).join('')}</div>`).join('')}</div></div>
        <div class="banner-nav"><div class="item" style="cursor:pointer"><p>电影</p><div class="list"><span>动作片</span></div></div></div>`);
      const found = await menu();
      assert.deepStrictEqual(outline(found), ['首页', ...Object.entries(groups)]);
      await run(`${tools}.click(${found[4].children[1].index}, '喜剧片')`);
      assert.strictEqual(await run('window.hit'), 'VIP影院/喜剧片');
    },
    'videos in a list named like a menu are not entries': async () => {
      await page('<nav><a href="/m">电影</a></nav><div class="section-nav-item">' + [1, 2, 3].map(i => `<div style="cursor:pointer"><img src="/${i}.jpg" width="100" height="130"><p>片${i}</p></div>`).join('') + '</div>');
      assert.deepStrictEqual(outline(await menu()), ['电影']);
    },
    'site name after a bar is left out of the title': async () => {
      await page('');
      await run('document.title = "兰香 - 完结 | 影院 | 在线观看"');
      assert.strictEqual((await read()).title, '兰香 - 完结');
    },
    'advert in a frame without an address is not a player': async () => {
      const frame = async (attributes, body) => {
        await page(`<h1>Film</h1><iframe ${attributes} style="width:400px;height:214px"></iframe><div><h3>选集</h3><div onclick="window.hit=1">立即播放</div></div>`);
        if (body) await run(`document.querySelector('iframe').contentDocument.body.innerHTML = ${JSON.stringify(body)}; 0`);
        return read();
      };
      const advert = await frame('', '<a href="https://ads.example/"><img src="/ad.gif"></a>');
      assert.deepStrictEqual([advert.hasPlayer, advert.play && advert.play.title], [false, '立即播放']);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(advert.play.url)})`), true);
      assert.strictEqual(await run('window.hit'), 1);
      assert.strictEqual((await frame('', '<video></video>')).hasPlayer, true);
      assert.strictEqual((await frame('src="/embed/1"')).hasPlayer, true);
    },
    'button that leads to the player': async () => {
      const play = async body => { await page(body); return JSON.parse(await run(`${tools}.page()`)).play; };
      const card = n => `<div style="cursor:pointer"><img src="/p${n}.png" width="160" height="90" style="cursor:pointer"><h3>Film ${n}</h3><button>Play</button></div>`;
      assert.strictEqual((await play('<h1>Film</h1><button>▶ Play</button>' + card(1) + card(2) + card(3))).scripted, true);
      assert.ok((await play('<h1>Film</h1><a href="/player/1"><span>立即播放</span></a>')).url.endsWith('/player/1'));
      for (const label of ['高清播放', '蓝光播放', '1080P播放', '國語播放']) assert.strictEqual((await play(`<h1>Film</h1><div>${label}</div>`)).title, label);
      assert.strictEqual((await play('<h1>Film</h1><div>粤语播放</div><div>国语播放</div>')).title, '粤语播放');
      for (const label of ['自动播放', '正在播放', '播放记录']) assert.strictEqual(await play(`<h1>Film</h1><div>${label}</div>`), null);
      assert.strictEqual(await play('<h1>Films</h1>' + card(1) + card(2) + card(3)), null);
      assert.strictEqual(await play('<h1>Film</h1><p>Play a part</p><video style="width:320px;height:180px"></video><button>Play</button>'), null);
    },
    'film listed as its only episode': async () => {
      const play = async body => { await page('<h1>Film</h1>' + body); return JSON.parse(await run(`${tools}.page()`)).play; };
      assert.ok((await play('<div class="playlist"><a href="/player/1">第1集</a></div>')).url.endsWith('/player/1'));
      const scripted = await play('<div><h3>选集</h3><ul><li onclick="window.hit=1"><span>第01集</span></li></ul></div>');
      assert.strictEqual(scripted.scripted, true);
      assert.strictEqual(await run(`${tools}.openCard(${JSON.stringify(scripted.url)})`), true);
      assert.strictEqual(await run('window.hit'), 1);
      assert.strictEqual(await play('<div class="info">Latest: <span>第12集</span></div>'), null);
      assert.strictEqual(await play('<div class="episodes"><video style="width:320px;height:180px"></video><a href="/player/1">第1集</a></div>'), null);
    },
    'page without menu or search': async () => {
      await page('<main><input type="password" name="q"><p>Hi</p></main>');
      assert.deepStrictEqual(await menu(), []);
      assert.strictEqual(await run(`${tools}.search("abc", null)`), false);
    },
  };
  let failures = 0;
  for (const [name, test] of Object.entries(cases)) {
    try { await test(); console.log(`ok    ${name}`); }
    catch (error) { failures++; console.log(`FAIL  ${name}\n${error.message}`); }
  }
  server.close();
  process.exitCode = failures ? 1 : 0;
}

async function inspect({ run, open }, url, text) {
  await open(url, 8000);
  console.log(JSON.stringify(outline(JSON.parse(await run(`${tools}.menu(null)`))), null, 1));
  const page = JSON.parse(await run(`${tools}.page()`));
  console.log(JSON.stringify({ ...page, videos: page.videos.slice(0, 5), found: page.videos.length }, null, 1));
  if (!text) return;
  console.log('search box found:', await run(`${tools}.search(${JSON.stringify(text)}, null)`));
  await sleep(4000);
  console.log('now at:', decodeURI(await run('location.href')));
}

const [url, text] = process.argv.slice(2);
withChrome(browser => url ? inspect(browser, url, text) : tests(browser))
  .catch(error => { console.error(error); process.exitCode = 1; });
