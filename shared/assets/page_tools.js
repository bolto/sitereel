// Reads a website's videos, menus and search box, so that apps can offer them natively.
// Runs inside the page, in Android's WebView and iOS's WKWebView alike; PageTools.kt builds the
// calls and reads the results. Results are JSON text because both platforms can return that.
(function () {
  'use strict';

  var MAX_ITEMS = 300;
  var MAX_TITLE = 40;
  var MENU_CLASS = /(^|[-_\s])(nav|navbar|navigation|menu|submenu|tabs?|category|categories|genres?|filters?|channels?)([-_\s]|$)/i;
  var SUBMENU = 'ul, ol, dl, [class*="sub"], [class*="drop"], [class*="child"]';
  var MENU_ENTRY_CLASS = /item|drop|parent|has-/i;
  var SEARCH_WORD = /search|query|keyword|搜索|搜寻|搜尋|查找|検索|검색|buscar|recherche|suche/i;
  var SEARCH_NAME = /^(q|s|k|wd|kw|key|keys|query|search|keyword|keywords|searchword)$/i;
  /** Entries for accounts, adverts and downloads, which lead to no videos. */
  var NOT_A_CATEGORY = /^(log ?in|sign ?in|sign ?up|register|advertise|(立即|立刻)?(登录|登入|登錄|注册|註冊)(账号|帳號|賬號)?|(升级|升級|开通|開通)\s*VIP|消息|系统公告|系統公告|广告|廣告|手机端|手機端|电视盒子端|電視盒子端|(VIP|会员|會員)\s*(权益|權益|特权|特權|中心)|我的|个人中心|個人中心|my account|account|profile)$/i;
  var HOME = /^(home|首页|首頁)$/i;
  var TEXT_TYPES = ['', 'text', 'search'];

  /** Like querySelectorAll, but also looks inside web components. */
  function all(selector, root) {
    var found = [];
    Array.prototype.forEach.call((root || document).querySelectorAll('*'), function (element) {
      if (element.matches(selector)) found.push(element);
      if (element.shadowRoot) found = found.concat(all(selector, element.shadowRoot));
    });
    return found;
  }

  /** The parent, stepping out of a web component where needed. */
  function parentElementOf(element) {
    return element.parentElement || element.getRootNode().host || null;
  }

  function classOf(element) {
    return element.getAttribute('class') || '';
  }

  function hints(element) {
    return ['id', 'class', 'name', 'type', 'placeholder', 'aria-label', 'title', 'action', 'role']
      .map(function (name) { return element.getAttribute(name) || ''; }).join(' ');
  }

  // ---- Menu ----

  function menuContainers(selector) {
    var found = selector ? all(selector) : all('*', document.body).filter(function (element) {
      return /^(NAV|HEADER)$/.test(element.tagName) ||
        /^(navigation|menu|menubar|tablist)$/.test(element.getAttribute('role') || '') ||
        (element.tagName !== 'MAIN' && MENU_CLASS.test(classOf(element) + ' ' + element.id));
    });
    // Keep the outermost of nested menus; the inner ones are its submenus.
    return found.filter(function (element) {
      return !found.some(function (other) { return other !== element && other.contains(element); });
    });
  }

  function hasPointer(element) {
    return getComputedStyle(element).cursor === 'pointer';
  }

  function isClickable(element) {
    if (element.matches('a, button, [role="menuitem"], [role="tab"], [role="link"]')) return true;
    // Script-driven menus use plain elements. The pointer cursor is inherited, so take its origin.
    var parent = parentElementOf(element);
    return hasPointer(element) && !(parent && hasPointer(parent));
  }

  /**
   * The entries of a menu that does not say what can be clicked, as on many pages made for phones:
   * short texts, at least three side by side.
   */
  function plainEntries(container) {
    function isShortText(element) {
      return !element.children.length && /\S/.test(element.textContent) && element.textContent.trim().length <= 12;
    }
    return all('*', container).filter(function (element) {
      return isShortText(element) && Array.prototype.filter.call(parentElementOf(element).children, function (other) {
        return other.tagName === element.tagName && isShortText(other);
      }).length >= 3;
    });
  }

  function withText(elements) {
    return Array.prototype.filter.call(elements, function (element) { return titleOf(element); });
  }

  /**
   * Splits a clickable block made of a label followed by a list, as hover menus often are, into
   * those parts. Returns null for an ordinary entry.
   */
  function splitBlock(element) {
    if (element.matches('a, button')) return null;
    var parts = withText(element.children);
    if (parts.length !== 2) return null;
    var entries = withText(parts[1].children);
    return entries.length ? { label: parts[0], entries: entries } : null;
  }

  function isShortPart(element) {
    return element.querySelectorAll('*').length <= 1 && titleOf(element).length <= 12;
  }

  /** Splits a block made of a heading followed directly by its entries, which its own tag or class tells apart. */
  function headedBlock(element) {
    if (element.children.length < 2 || element.matches('a, button') || element.querySelector(PICTURES)) return null;
    var parts = withText(element.children);
    function kind(part) { return part.tagName + ' ' + classOf(part).split(/\s+/)[0]; }
    if (parts.length < 2 || kind(parts[0]) === kind(parts[1]) || !parts.every(isShortPart)) return null;
    if (!parts.slice(2).every(function (part) { return kind(part) === kind(parts[1]); })) return null;
    return { label: parts[0], entries: parts.slice(1) };
  }

  /** The blocks of a full menu that lists every heading with its entries, or none if there is no such menu. */
  function fullMenu(containers) {
    var byParent = new Map();
    containers.forEach(function (container) {
      all('*', container).forEach(function (element) {
        var block = headedBlock(element);
        if (!block) return;
        var parent = parentElementOf(element);
        byParent.set(parent, (byParent.get(parent) || []).concat(block));
      });
    });
    function size(blocks) { return blocks.reduce(function (sum, block) { return sum + block.entries.length; }, 0); }
    var best = [];
    byParent.forEach(function (blocks) { if (blocks.length >= 3 && size(blocks) > size(best)) best = blocks; });
    return size(best) >= 9 ? best : [];
  }

  function titleOf(element) {
    // Leave out any submenu nested inside the entry itself.
    var copy = element.cloneNode(true);
    all('ul, ol, dl, script, style, svg', copy).forEach(function (child) { child.remove(); });
    return (copy.textContent || '').replace(/\s+/g, ' ').trim();
  }

  function siteOf(host) {
    return host.split('.').slice(-2).join('.');
  }

  /** The address an entry leads to, null if it only works by clicking, or undefined to skip it. */
  function addressOf(element) {
    var href = element.tagName === 'A' ? (element.getAttribute('href') || '').trim() : '';
    if (!href || href === '#' || /^javascript:/i.test(href)) return null;
    if (!/^https?:$/.test(element.protocol)) return undefined;
    return siteOf(element.hostname) === siteOf(location.hostname) ? element.href : undefined;
  }

  function parentOf(item, items, container) {
    var above = item.element.parentElement;
    var submenu = above && above.closest(SUBMENU);
    while (submenu && submenu !== container && container.contains(submenu)) {
      var owner = submenu.parentElement;
      if (owner && owner !== container && (/^(LI|DD)$/.test(owner.tagName) || MENU_ENTRY_CLASS.test(classOf(owner)))) {
        var parents = items.filter(function (other) {
          return owner.contains(other.element) && !submenu.contains(other.element);
        });
        if (parents.length === 1) return parents[0];
      }
      submenu = owner && owner.closest(SUBMENU);
    }
    return null;
  }

  function menu(selector) {
    var roots = [];
    var elements = [];
    var seen = {};
    var containers = menuContainers(selector);
    // Where the site has a menu of everything, that is its menu. The rest only repeats parts of it.
    var full = fullMenu(containers);
    containers.forEach(function (container, position) {
      if (full.length && position > 0) return;
      var items = [];
      var add = function (element, parent) {
        var title = titleOf(element);
        var url = addressOf(element);
        if (!title || title.length > MAX_TITLE || NOT_A_CATEGORY.test(title) || url === undefined) return null;
        // With a picture of its own it is a video, in a list whose name is like that of a menu.
        if (all('img', element).some(function (picture) { return isBig(picture, 80, 50); })) return null;
        // The same menu is often present twice, for wide and for narrow screens. Within one menu,
        // though, entries without an address may share a title, such as a genre of both films and TV.
        var key = title + '\n' + url;
        if (seen[key] && (url || seen[key] !== container)) return null;
        if (elements.length >= MAX_ITEMS) return null;
        seen[key] = container;
        var item = { element: element, parent: parent, entry: { index: elements.length, title: title, url: url, children: [] } };
        items.push(item);
        elements.push(element);
        return item;
      };
      var addBlock = function (block) {
        var label = add(block.label, null);
        if (label) block.entries.forEach(function (entry) { add(entry, label); });
      };
      if (full.length) {
        var home = containers.reduce(function (found, one) { return found.concat(all('*', one)); }, [])
          .filter(function (element) { return HOME.test(titleOf(element)); }).pop();
        var first = home && add(home, null);
        // Clicking it leads nowhere on the home page itself.
        if (first) first.entry.url = first.entry.url || location.origin + '/';
        full.forEach(addBlock);
        items.forEach(function (item) { (item.parent ? item.parent.entry.children : roots).push(item.entry); });
        return;
      }
      var clickable = all('*', container).filter(isClickable);
      if (!withText(clickable).length) clickable = plainEntries(container);
      clickable.forEach(function (element) {
        var block = splitBlock(element);
        if (block) addBlock(block); else add(element, null);
      });
      items.forEach(function (item) {
        var parent = item.parent || parentOf(item, items, container);
        (parent ? parent.entry.children : roots).push(item.entry);
      });
    });
    window.__pageToolsMenu = elements;
    // Next to an entry for VIP videos, one that only says VIP is about membership.
    var hasVipVideos = roots.some(function (entry) { return /^VIP./i.test(entry.title); });
    return JSON.stringify(roots.filter(function (entry) {
      return !(hasVipVideos && /^VIP$/i.test(entry.title) && !entry.children.length);
    }));
  }

  /**
   * Follows an entry that has no address, using the index from the latest menu() call. False if the page
   * no longer has the entry with that title.
   */
  function click(index, title) {
    var element = (window.__pageToolsMenu || [])[index];
    if (!element || !element.isConnected || (title && titleOf(element) !== title)) return false;
    element.click();
    return true;
  }

  // ---- Search ----

  function searchScore(input) {
    if (TEXT_TYPES.indexOf((input.getAttribute('type') || '').toLowerCase()) < 0) return 0;
    if (input.disabled || input.readOnly) return 0;
    var score = 0;
    if (input.type === 'search') score += 4;
    if (SEARCH_NAME.test(input.name)) score += 3;
    if (SEARCH_WORD.test(hints(input))) score += 3;
    if (input.form && SEARCH_WORD.test(hints(input.form))) score += 2;
    if (input.closest('[role="search"], [class*="search"], [id*="search"]')) score += 2;
    if (score && input.offsetParent) score += 1; // Prefer one that is visible.
    return score;
  }

  function searchBox(selector) {
    if (selector) return all(selector)[0] || null;
    return all('input').map(function (input) { return { input: input, score: searchScore(input) }; })
      .filter(function (candidate) { return candidate.score > 0; })
      .sort(function (a, b) { return b.score - a.score; })
      .map(function (candidate) { return candidate.input; })[0] || null;
  }

  /** Looks near the box for the button that starts the search. */
  function searchButton(input) {
    var area = input.parentElement;
    for (var level = 0; area && area !== document.body && level < 3; level++, area = area.parentElement) {
      var button = all('button, a, i, span, div, svg, img, input[type="button"]', area).filter(function (element) {
        return !element.contains(input) && hasPointer(element) &&
          SEARCH_WORD.test(hints(element) + ' ' + (element.textContent || '').slice(0, 20));
      })[0];
      if (button) return button;
    }
    return null;
  }

  function pressEnter(input) {
    ['keydown', 'keypress', 'keyup'].forEach(function (type) {
      input.dispatchEvent(new KeyboardEvent(type, {
        key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true
      }));
    });
  }

  /** Types into the page's own search box and submits it. Returns false if there is none. */
  function search(text, selector) {
    var input = searchBox(selector);
    if (!input) return false;
    input.focus();
    // Frameworks such as React replace the value property, so use the browser's own setter.
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, text);
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('change', { bubbles: true }));

    // Frameworks apply the new value a moment later, so submit after that.
    setTimeout(function () {
      var form = input.form;
      if (form) form.target = '_self';
      var submit = form && form.querySelector('[type="submit"], button:not([type])');
      var button = submit || searchButton(input);
      if (button) button.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
      else if (form && form.hasAttribute('action')) form.requestSubmit ? form.requestSubmit() : form.submit();
      else pressEnter(input);
      input.blur();
    }, 100);
    return true;
  }

  // ---- Videos ----

  var PICTURES = 'img, video, [data-original], [data-src], [data-bg], [style*="background"]';
  var NEXT_PAGE = /^(next|next page|older posts|下一页|下一頁|下页|下頁|后一页|後一頁|次へ|›|»|>|>>)$/i;
  var PREVIOUS_PAGE = /^(prev|previous|previous page|newer posts|上一页|上一頁|上页|上頁|前一页|前一頁|前へ|‹|«|<|<<)$/i;
  var PAGER = /(^|[-_\s])(pagination|pager|paging|paginator|page-?(nav|list|numbers?))([-_\s]|$)/i;
  var EPISODE = /^(第\s*\d+\s*[集话話回期]\s*(完|完结|完結|大结局|大結局)?|\d{1,3}|(ep|episode|e)\.?\s*\d+)$/i;
  /** What websites put beside an episode's name, such as on the newest one. Not for trailers, which are no episodes. */
  var BADGE = '(?:最新|新|最热|最熱|热|熱|免费|免費|限免|会员|會員|vip|new|hot|free)';
  var BADGES = new RegExp('^' + BADGE + '\\s*(?=第|\\d|e)|\\s*' + BADGE + '$', 'gi');
  var EPISODES_WORD = /选集|選集|剧集|劇集|episode/i;
  var EPISODE_LIST = /选集|選集|剧集|劇集|播放(列表|源|线路)|播放(清單|來源|線路)|episodes|play-?list/i;
  var CURRENT = /(^|[-_\s])(active|current|selected|cur|on)([-_\s]|$)/i;
  /** Chinese ones may name the quality or the language, but "autoplay" and "now playing" are no such buttons. */
  var PLAY_WORD = /^(play|watch)( (now|video|film|movie|trailer|online))?$|^(立即|马上|馬上|在线|在線|線上|高清|超清|标清|標清|蓝光|藍光|正片|HD|BD|4K|\d{3,4}P|国语|國語|粤语|粵語|英语|英語|原声|原聲|中字)?(播放|观看|觀看)$/i;
  var NOT_A_TITLE = /^([\d:.\s%]+|png|jpe?g|gif|webp|svg|image|img|pic|picture|poster|cover|thumbnail|图片|圖片|封面)$/i;
  /** A control that shows the rest of a list of episodes, and the parts that a long one is split into. */
  var MORE_WORD = /^(更多|全部|查看全部|查看更多|(展开|展開)全部|全部(剧集|劇集|选集|選集)|more|all|(show|view|see) (all|more)|(all|more) episodes)[\s>›»]*$/i;
  var RANGE = /^第?\s*\d+\s*[-–—~～至到]\s*\d+\s*[集话話回期]?$/;
  var MAX_VIDEOS = 300;
  var MAX_EPISODES = 2000;

  function clean(text) {
    return (text || '').replace(/\s+/g, ' ').trim();
  }

  /** The name of the episode that the element shows, without any badge, or null if it shows something else. */
  function episodeName(element) {
    var name = clean(clean(element.textContent).replace(BADGES, ''));
    return EPISODE.test(name) ? name : null;
  }

  function isBig(element, width, height) {
    var box = element.getBoundingClientRect();
    return box.width >= width && box.height >= height;
  }

  function hasAncestor(element, test) {
    for (var above = element; above; above = parentElementOf(above)) if (test(above)) return true;
    return false;
  }

  /** Whether the element belongs to the site's frame rather than to the content of the page. */
  function isInFrame(element) {
    var isContent = false;
    return hasAncestor(element, function (above) {
      if (/^(MAIN|ARTICLE)$/.test(above.tagName)) isContent = true;
      return !isContent && (/^(HEADER|NAV|FOOTER)$/.test(above.tagName) ||
        /^(banner|navigation|contentinfo)$/.test(above.getAttribute('role') || ''));
    });
  }

  function resolve(address) {
    try {
      var url = new URL(address, document.baseURI);
      return /^https?:$/.test(url.protocol) ? url.href : null;
    } catch (_) {
      return null;
    }
  }

  function imageOf(element) {
    // Pages that load pictures late keep the real address in an attribute, with a filler in src.
    var late = ['data-original', 'data-src', 'data-lazy-src', 'data-bg']
      .map(function (name) { return element.getAttribute(name); }).filter(Boolean)[0];
    var background = /url\(["']?(.*?)["']?\)/.exec(getComputedStyle(element).backgroundImage);
    var address = late || (element.tagName === 'VIDEO' ? element.poster : element.currentSrc || element.src) ||
      (background && background[1]);
    return address ? resolve(address) : null;
  }

  /** A heading's own text, without a subtitle such as the cast that some sites nest inside it. */
  function headingOf(element) {
    var copy = element.cloneNode(true);
    all('p, small', copy).forEach(function (child) { child.remove(); });
    return clean(titleOf(copy)) || titleOf(element);
  }

  /** The text that stands out most, by its size and weight. */
  function prominentText(root) {
    var best = '';
    var most = 0;
    all('*', root).forEach(function (element) {
      var text = element.children.length ? '' : clean(element.textContent);
      if (text.length < 2 || NOT_A_TITLE.test(text)) return;
      var style = getComputedStyle(element);
      var weight = parseFloat(style.fontSize) * (parseInt(style.fontWeight, 10) >= 600 ? 1.2 : 1);
      if (weight > most) { most = weight; best = text; }
    });
    return best;
  }

  /** The link that a picture stands for: the one around it, or the only one right beside it. */
  function linkOf(picture) {
    for (var around = picture; around; around = parentElementOf(around)) {
      if (around.tagName === 'A') return around;
    }
    var above = picture.parentElement;
    for (var level = 0; above && level < 3; level++, above = above.parentElement) {
      if (above.querySelectorAll(PICTURES).length > 1) return null;
      var links = above.querySelectorAll('a[href]');
      if (links.length) return links[0];
    }
    return null;
  }

  /** What videos() found last, with the elements. */
  var cardsFound = [];

  function videos() {
    var here = location.href.split('#')[0];
    var byUrl = {};
    var cards = [];
    var plain = [];
    all(PICTURES).forEach(function (picture) {
      var link = linkOf(picture);
      if (!(isBig(picture, 80, 50) || (link && isBig(link, 80, 50))) || isInFrame(picture)) return;
      var url = link && addressOf(link);
      var image = imageOf(picture);
      // A picture that is still to load has none yet, but its card is already there.
      if ((!image && picture.tagName !== 'IMG') || url === undefined) return;
      // Some sites have no links, and open a video by script when its picture is clicked.
      var scripted = !url && hasPointer(picture);
      if (!url && !scripted && image && isBig(picture, 80, 50)) {
        plain.push({ url: null, image: image, picture: picture, link: null, plain: true });
      }
      if (!scripted && (!url || url.split('#')[0] === here || byUrl[url])) return;
      if (url) byUrl[url] = true;
      cards.push({ url: scripted ? null : url, image: image, picture: picture, link: link });
    });

    // Some pages do not say that their pictures can be clicked. Then a list of alike ones will do.
    if (!cards.length) cards = plain;

    // A card reaches up to the last element that holds no other card.
    var held = new Map();
    cards.forEach(function (card) {
      for (var above = card.picture; above; above = parentElementOf(above)) held.set(above, (held.get(above) || 0) + 1);
    });
    var uses = {};
    cards.forEach(function (card) {
      var root = card.picture;
      for (var level = 0; level < 8; level++) {
        var above = parentElementOf(root);
        if (!above || held.get(above) > 1 || /^(BODY|MAIN)$/.test(above.tagName)) break;
        root = above;
      }
      card.root = root;
      var sameLink = card.url ? all('a', root).filter(function (link) { return addressOf(link) === card.url; }) : [];
      var texts = all('h1, h2, h3, h4, h5, h6', root).map(headingOf)
        .concat(sameLink.concat(all('[class*="title"], [class*="name"]', root)).map(titleOf));
      (card.link ? [card.link] : []).concat(sameLink).forEach(function (link) {
        texts.push(link.getAttribute('title'), link.getAttribute('aria-label'));
      });
      texts.push(card.picture.getAttribute('alt'), prominentText(root));
      card.titles = texts.map(clean).filter(function (text, index, list) {
        return text.length > 1 && !NOT_A_TITLE.test(text) && list.indexOf(text) === index;
      });
      card.text = clean(titleOf(root));
      card.titles.forEach(function (text) { uses[text] = (uses[text] || 0) + 1; });
    });
    // Kept while the address is the same, as a page may take cards out that the app still shows.
    if (window.__pageToolsCardsOf !== here) window.__pageToolsCards = {};
    window.__pageToolsCardsOf = here;
    var kept = window.__pageToolsCards;
    var scriptedCards = {};
    cardsFound = cards;
    return cards.filter(function (card) {
      return !card.plain || cards.filter(function (other) {
        return other.root.parentNode === card.root.parentNode && other.root.tagName === card.root.tagName;
      }).length >= 3;
    }).map(function (card) {
      // Text that is on several cards, such as "Play video", names none of them.
      var title = card.titles.filter(function (text) { return uses[text] === 1; })[0] ||
        card.titles.filter(function (text) { return uses[text] < 3; })[0] ||
        (NOT_A_TITLE.test(card.text) ? '' : card.text);
      if (!title) return null;
      // Without an address, a card is told apart by its name.
      var url = card.url || here + '#video=' + encodeURIComponent(title);
      if (!card.url && scriptedCards[url]) return null;
      if (!card.url) kept[url] = scriptedCards[url] = card.picture;
      return { title: title.slice(0, 200), url: url, image: card.image, scripted: !card.url };
    }).filter(Boolean).slice(0, MAX_VIDEOS);
  }

  /** Opens a card or an episode that has no address, as if it were clicked. */
  function openCard(url) {
    var state = window.__pageToolsGathered;
    if (state && state.busy) window.__pageToolsGathered = null; // Which stops it.
    if (clickKept(url)) return true;
    var listed = state && state.here === address() && state.found.filter(function (one) { return one.url === url; })[0];
    if (!listed) return false;
    reveal(listed);
    return true;
  }

  function clickKept(url) {
    var element = (window.__pageToolsCards || {})[url];
    if (!element || !element.isConnected) return false;
    // A page may use the element of one episode for another, when it shows the next part of its list.
    var text = (window.__pageToolsTexts || {})[url];
    if (text !== undefined && clean(element.textContent) !== text) return false;
    element.click();
    return true;
  }

  function isInPagination(element) {
    return hasAncestor(element, function (above) { return /pag(e|ination)/i.test(classOf(above)) && above.tagName !== 'BODY'; });
  }

  /**
   * The episodes of a page that opens them by script and does not mark them: at least three side by side.
   * Mere numbers could be anything, so those need something nearby to say that they are episodes.
   */
  function plainEpisodes() {
    var groups = new Map();
    all('*', document.body).forEach(function (element) {
      if (element.childElementCount > 4 || element.textContent.length > 60) return;
      var title = episodeName(element);
      if (!title || /^(SCRIPT|STYLE)$/.test(element.tagName) || isInFrame(element) || isInPagination(element)) return;
      var parent = parentElementOf(element);
      groups.set(parent, (groups.get(parent) || []).concat({ title: title, element: element }));
    });
    var seen = {};
    var found = [];
    groups.forEach(function (group, parent) {
      var around = parentElementOf(parent) || parent;
      var says = [parent, around].some(function (one) {
        return !/^(BODY|MAIN)$/.test(one.tagName) && (EPISODES_WORD.test(classOf(one) + ' ' + one.id) || EPISODES_WORD.test((one.textContent || '').slice(0, 40)));
      });
      if (group.length < 3 || (/^\d+$/.test(group[0].title) && !says)) return;
      // Several sources of the same video may each list its episodes.
      group.forEach(function (one) { if (!seen[one.title]) { seen[one.title] = true; found.push(one); } });
    });
    var here = location.href.split('#')[0];
    return found.slice(0, MAX_EPISODES).map(function (one) {
      var url = here + '#episode=' + encodeURIComponent(one.title);
      var target = one.element;
      for (var inner = target; inner; inner = Array.prototype.filter.call(target.children, function (child) {
        return episodeName(child) === one.title;
      })[0]) target = inner;
      window.__pageToolsCards[url] = target; // Which videos() has made, for this address.
      window.__pageToolsTexts = window.__pageToolsTexts || {};
      window.__pageToolsTexts[url] = clean(target.textContent);
      return { title: one.title, url: url, scripted: true, current: CURRENT.test(classOf(one.element)), element: one.element };
    });
  }

  function episodes() {
    var seen = {};
    var found = all('a[href]').filter(function (link) {
      var url = addressOf(link);
      if (!url || seen[url] || !episodeName(link) || isInFrame(link)) return false;
      if (isInPagination(link)) return false;
      return (seen[url] = true);
    }).map(function (link) {
      var parent = link.parentElement;
      var marked = CURRENT.test(classOf(link)) || (all('a', parent).length === 1 && CURRENT.test(classOf(parent)));
      return { title: episodeName(link), url: addressOf(link), current: marked, element: link };
    });
    // Marks that several have say something else.
    if (found.filter(function (one) { return one.current; }).length > 1) found.forEach(function (one) { one.current = false; });
    return found.length > 1 ? found.slice(0, MAX_EPISODES) : plainEpisodes();
  }

  // ---- Episodes that the page shows only when asked ----

  function address() {
    return location.href.split('#')[0];
  }

  /** Calls [then] once [test] holds, or after [most] milliseconds anyway. */
  function when(test, most, then) {
    var end = Date.now() + most;
    (function look() {
      if (test() || Date.now() >= end) then(); else setTimeout(look, 30);
    })();
  }

  /** Clicks what the user did not choose, so it must not open any window. */
  function clickQuietly(element) {
    var open = window.open;
    window.open = function () { return null; };
    try { element.click(); } finally { window.open = open; }
  }

  function leadsNowhere(element) {
    var link = element.closest('a');
    return !link || addressOf(link) === null;
  }

  /** The control beside a list of episodes that shows the rest of them, or null. */
  function moreControl(listed) {
    var above = listed.length ? parentElementOf(listed[0].element) : null;
    for (var level = 0; above && level < 4 && !/^(BODY|MAIN)$/.test(above.tagName); level++, above = parentElementOf(above)) {
      if (!EPISODES_WORD.test(classOf(above) + ' ' + above.id + ' ' + (above.textContent || '').slice(0, 40))) continue;
      var found = innermost(all('*', above).filter(function (element) {
        return MORE_WORD.test(clean(element.textContent)) && isBig(element, 8, 8) && leadsNowhere(element);
      }));
      if (found.length) return found[0];
    }
    return null;
  }

  /** Also of episodes that episodes() leaves out, as they are elsewhere on the page too. */
  function holdsEpisodes(element) {
    return all('*', element).some(function (one) {
      return one.textContent.length <= 60 && episodeName(one) && !RANGE.test(clean(one.textContent));
    });
  }

  /** The parts of a long list of episodes, such as "1-100", of which the page shows one at a time. */
  function rangeTabs() {
    var groups = new Map();
    innermost(all('*', document.body).filter(function (element) {
      return element.childElementCount < 3 && element.textContent.length < 40 && RANGE.test(clean(element.textContent)) &&
        !/^(SCRIPT|STYLE)$/.test(element.tagName) && leadsNowhere(element) && !isInFrame(element);
    })).forEach(function (element) {
      var item = element;
      while (parentElementOf(item) && parentElementOf(item).childElementCount === 1) item = parentElementOf(item);
      var parent = parentElementOf(item);
      if (!parent) return;
      var marked = CURRENT.test(classOf(element)) || CURRENT.test(classOf(item));
      groups.set(parent, (groups.get(parent) || []).concat({ title: clean(element.textContent), element: element, current: marked }));
    });
    var best = [];
    groups.forEach(function (group, parent) {
      if (group.length < 2 || best.length) return;
      for (var level = 0, above = parent; above && level < 4 && !/^(BODY|MAIN)$/.test(above.tagName); level++, above = parentElementOf(above)) {
        if (holdsEpisodes(above)) { best = group; return; }
      }
    });
    return best;
  }

  function closers() {
    return all('[class*="close"], [class*="cross"], [class*="overlay"], [class*="mask"]').filter(function (element) {
      return isBig(element, 8, 8) && leadsNowhere(element);
    });
  }

  /** Closes what has opened since [before], preferably by its button. */
  function closeOpened(before) {
    var opened = closers().filter(function (element) { return before.indexOf(element) < 0; });
    var button = opened.filter(function (element) { return /close|cross/.test(classOf(element)); })[0] || opened[0];
    if (button) clickQuietly(button);
  }

  function numberIn(title) {
    return parseInt(/\d+/.exec(title)[0], 10);
  }

  /** In the order of the page's own list, as its parts may come in another one. */
  function inOrder(found, first) {
    var numbers = found.map(function (one) { return numberIn(one.title); });
    // The same numbers again are those of another source, which should stay together.
    if (new Set(numbers).size !== numbers.length) return found;
    var descending = first.length > 1 && numberIn(first[0].title) > numberIn(first[1].title);
    return found.slice().sort(function (a, b) { return (numberIn(a.title) - numberIn(b.title)) * (descending ? -1 : 1); });
  }

  /**
   * Goes through all parts of the list of episodes, out of sight. Takes a moment, as the page fills each in by
   * script. [state] has the result in the end, or is not done if the page went on to something else.
   */
  function gather(state, first) {
    var byUrl = {};
    var found = [];
    var before = closers();
    var control = moreControl(first);
    state.busy = true;
    state.tries++;
    state.first = first;

    function goesOn() {
      var same = window.__pageToolsGathered === state && state.here === address() && (!control || control.isConnected);
      if (!same) state.busy = false;
      return same;
    }
    function collect(listed, tab) {
      listed.forEach(function (one) {
        var known = byUrl[one.url];
        // One that was there from the start may be in a part too, and only be found there once another was shown.
        if (known) { known.tab = known.tab || tab; return; }
        found.push(byUrl[one.url] = { title: one.title, url: one.url, scripted: one.scripted, tab: tab });
      });
    }
    function signature() {
      return episodes().map(function (one) { return one.url; }).join();
    }
    function finish() {
      if (control) closeOpened(before);
      state.found = inOrder(found, first).slice(0, MAX_EPISODES);
      state.done = true;
      state.busy = false;
    }
    function walk(titles) {
      if (!goesOn()) return;
      if (!titles.length) return finish();
      var tab = rangeTabs().filter(function (one) { return one.title === titles[0]; })[0];
      if (!tab) return walk(titles.slice(1));
      var shown = signature();
      if (!tab.current) clickQuietly(tab.element);
      when(function () { return tab.current || signature() !== shown; }, 1500, function () {
        if (!goesOn()) return;
        collect(episodes(), tab.title);
        walk(titles.slice(1));
      });
    }

    collect(first, null);
    var shown = signature();
    if (control) clickQuietly(control);
    when(function () { return !control || rangeTabs().length || signature() !== shown; }, 1500, function () {
      if (!goesOn()) return;
      var listed = episodes();
      var tabs = rangeTabs();
      if (!tabs.length) collect(listed, null);
      // The open one first, as it needs no click.
      tabs.sort(function (a, b) { return b.current - a.current; });
      walk(tabs.map(function (one) { return one.title; }));
    });
  }

  /** Opens an episode that the page does not show at the moment. */
  function reveal(one) {
    var here = address();
    function tab() {
      return rangeTabs().filter(function (other) { return other.title === one.tab; })[0];
    }
    function open() {
      var part = tab();
      if (part) clickQuietly(part.element);
      var opened = false;
      when(function () {
        if (address() !== here) return true;
        episodes(); // Notes the elements that are there now.
        return (opened = opened || clickKept(one.url));
      }, 2000, function () {});
    }
    if (tab()) return open();
    var control = moreControl(episodes());
    if (control) clickQuietly(control);
    when(function () { return !one.tab || tab(); }, 1500, open);
  }

  /** The address of the episode that is marked as the open one, or null. */
  function markedIn(listed) {
    return listed.filter(function (one) { return one.current; }).map(function (one) { return one.url; })[0] || null;
  }

  /** All episodes, with those that the page shows only when asked. Until they are there, [gathering] is true. */
  function allEpisodes() {
    var listed = episodes();
    var state = window.__pageToolsGathered;
    var isOther = state && state.done && listed.length && !listed.some(function (one) {
      return state.found.some(function (other) { return other.url === one.url; });
    });
    if (!state || state.here !== address() || isOther) {
      state = window.__pageToolsGathered = { here: address(), tries: 0, seen: null, busy: false, done: false, first: [], found: [] };
    }
    if (state.busy) return { list: state.first, gathering: true };
    if (state.done) {
      // Going through the parts may have moved the page's mark. It counts again once it moves from there.
      var mark = markedIn(listed);
      if (state.left === undefined) state.left = mark;
      var open = mark === state.left ? markedIn(state.first) : mark;
      return {
        list: state.found.map(function (one) {
          return { title: one.title, url: one.url, scripted: one.scripted, current: open === one.url };
        }),
        gathering: false
      };
    }
    if (!listed.length || state.tries >= 3 || !(moreControl(listed) || rangeTabs().length)) return { list: listed, gathering: false };
    // Only once the list stays the same, as it may still be that of the page before.
    var seen = listed.map(function (one) { return one.url; }).join();
    if (state.seen === seen) gather(state, listed);
    state.seen = seen;
    return { list: listed, gathering: true };
  }

  /**
   * What the page of a single film has to open its player on another page: a control that says "play". Those on
   * the cards of other videos do not count, nor do any that are repeated, as in a list.
   */
  function playControl(cards) {
    var others = otherVideos(cards);
    var found = all('a, button, [role="button"], div, span', document.body).filter(function (element) {
      if (element.childElementCount > 3 || element.textContent.length > 40 || !isBig(element, 16, 16)) return false;
      var says = [element.textContent, element.getAttribute('aria-label'), element.getAttribute('title')].some(function (text) {
        return PLAY_WORD.test(clean((text || '').replace(/[▶►⏵]/g, '')));
      });
      return says && !isInFrame(element) && !others.some(function (root) { return root.contains(element); });
    });
    found = innermost(found);
    return found.length && found.length <= 2 ? leadsOn(found[0]) : null;
  }

  /**
   * Some pages of a single film list it as the only episode, rather than have a button that says "play". One that
   * nothing nearby calls a list of episodes may be no more than a note, such as which one came out last.
   */
  function onlyEpisode(cards) {
    var others = otherVideos(cards);
    var found = innermost(all('a, button, [role="button"], li, div, span', document.body).filter(function (element) {
      var title = episodeName(element);
      if (!title || /^\d+$/.test(title) || !isBig(element, 16, 16) || isInFrame(element)) return false;
      if (others.some(function (root) { return root.contains(element); })) return false;
      for (var level = 0, one = parentElementOf(element); one && level < 3; level++, one = parentElementOf(one)) {
        if (/^(BODY|MAIN)$/.test(one.tagName)) return false;
        var text = clean(one.textContent);
        if (EPISODE_LIST.test(classOf(one) + ' ' + one.id)) return true;
        if (text.length <= 200 && EPISODE_LIST.test(text.split(title).join(' '))) return true;
      }
      return false;
    }));
    return found.length === 1 ? leadsOn(found[0]) : null;
  }

  function otherVideos(cards) {
    var heading = all('h1')[0];
    return cards.map(function (card) { return card.root; }).filter(function (root) { return !heading || !root.contains(heading); });
  }

  /** Of elements within each other. A click on the innermost reaches the rest. */
  function innermost(found) {
    return found.filter(function (element) {
      return !found.some(function (other) { return other !== element && element.contains(other); });
    });
  }

  /** Where an element leads, or null if that is nowhere else. */
  function leadsOn(element) {
    var link = element.closest('a[href]');
    var url = link && addressOf(link);
    if (url === undefined || (url && url.split('#')[0] === location.href.split('#')[0])) return null;
    if (url) return { title: clean(titleOf(link)), url: url, scripted: false };
    var key = location.href.split('#')[0] + '#play';
    window.__pageToolsCards[key] = element; // Which videos() has made, for this address.
    return { title: clean(element.textContent), url: key, scripted: true };
  }

  function nextPage() {
    var link = all('a[rel~="next"], link[rel~="next"]')[0] || all('a[href]').filter(function (element) {
      return [element.textContent, element.getAttribute('aria-label'), element.title]
        .some(function (text) { return NEXT_PAGE.test(clean(text)); });
    })[0];
    if (!link) return null;
    var url = link.tagName === 'A' ? addressOf(link) : resolve(link.href);
    return url && url.split('#')[0] !== location.href.split('#')[0] ? url : null;
  }

  /**
   * The buttons for the pages of a list, where they work by script. Empty for a list whose next page has an
   * address, which nextPage() gives.
   */
  function listPages() {
    var pagers = all('*', document.body).filter(function (element) {
      return PAGER.test(classOf(element) + ' ' + element.id) && isBig(element, 60, 10);
    });
    var pager = pagers.filter(function (element) {
      return !pagers.some(function (other) { return other !== element && other.contains(element); });
    }).pop();
    if (!pager) return [];
    function says(element, words, part) {
      return part.test(classOf(element)) || [element.textContent, element.getAttribute('aria-label'), element.title]
        .some(function (text) { return words.test(clean(text)); });
    }
    function isOff(element) {
      return element.disabled || element.getAttribute('aria-disabled') === 'true' || /disabled/i.test(classOf(element));
    }
    var here = location.href.split('#')[0];
    var found = all('a, button, li, span, div', pager).map(function (element) {
      if (!isBig(element, 8, 8) || element.textContent.trim().length > 12) return null;
      var text = clean(element.textContent);
      var step = says(element, PREVIOUS_PAGE, /(^|[-_\s])prev(ious)?([-_\s]|$)/i) ? -1 : says(element, NEXT_PAGE, /(^|[-_\s])next([-_\s]|$)/i) ? 1 : 0;
      if (!step && !/^(\d+|…|\.{2,3})$/.test(text)) return null;
      return { element: element, title: step ? '' : text.replace(/^\.+$/, '…'), step: step };
    }).filter(Boolean);
    // The outermost of an item's parts, unless that holds several items.
    found = found.filter(function (one) {
      return !found.some(function (other) { return other !== one && other.element.contains(one.element); });
    });
    if (found.filter(function (one) { return /\d/.test(one.title); }).length < 2) return [];
    return found.filter(function (one) { return !(one.step && isOff(one.element)); }).map(function (one, index) {
      var target = one.element;
      while (target.childElementCount === 1 && /^(A|BUTTON)$/.test(target.firstElementChild.tagName)) target = target.firstElementChild;
      var url = here + '#page=' + index;
      window.__pageToolsCards[url] = target; // Which videos() has made, for this address.
      var current = !one.step && (CURRENT.test(classOf(one.element)) || CURRENT.test(classOf(target)) ||
        !!one.element.getAttribute('aria-current') || !!target.getAttribute('aria-current'));
      return { title: one.title, url: url, step: one.step, current: current };
    });
  }

  function players() {
    return all('video, iframe').filter(function (element) {
      return isBig(element, 240, 130) && (element.tagName === 'VIDEO' || framesPlayer(element));
    });
  }

  /** Whether a frame may be a player. Scripts of adverts write theirs into frames without an address. */
  function framesPlayer(frame) {
    if (/^https?:/.test(frame.src)) return true;
    try {
      return !!frame.contentDocument.querySelector('video');
    } catch (_) {
      return false;
    }
  }

  /** The main heading, without the controls or site name that often follow it. */
  function pageTitle() {
    var heading = all('h1').filter(function (element) { return isBig(element, 2, 2); }).map(titleOf).filter(Boolean)[0];
    var title = clean(document.title);
    // Sites put their name and slogan after a bar.
    if (!heading) return (title.split(' | ')[0].trim() || title).slice(0, 200);
    var same = 0;
    while (same < heading.length && heading[same] === title[same]) same++;
    return (same > 3 ? heading.slice(0, same) : heading).trim().slice(0, 200);
  }

  /** Everything needed to show this page natively. */
  function page() {
    var media = [];
    var cards = videos();
    var every = allEpisodes();
    var listed = every.list;
    all('video, video source').forEach(function (element) {
      // With an empty attribute, src gives the address of the page.
      var address = element.currentSrc || (element.getAttribute('src') && element.src);
      var url = address && resolve(address);
      if (url && media.indexOf(url) < 0) media.push(url);
    });
    var hasPlayer = players().length > 0;
    var next = nextPage();
    return JSON.stringify({
      play: hasPlayer || listed.length ? null : playControl(cardsFound) || onlyEpisode(cardsFound),
      url: location.href, title: pageTitle(), videos: cards,
      episodes: listed.map(function (one) { return { title: one.title, url: one.url, scripted: !!one.scripted }; }),
      gathering: every.gathering,
      episode: listed.filter(function (one) { return one.current; }).map(function (one) { return one.title; })[0] || null, next: next, pages: next || !cards.length ? [] : listPages(), hasPlayer: hasPlayer, media: media,
      size: document.getElementsByTagName('*').length
    });
  }

  /** Starts the page's own player, silently, for sites that only then ask for the stream. */
  function play() {
    var player = players()[0];
    if (!player) return false;
    all('video').forEach(function (video) { video.muted = true; });
    var area = player;
    for (var level = 0; area && area.tagName !== 'BODY' && level < 4; level++, area = parentElementOf(area)) {
      var button = all('a, button, div, span', area).filter(function (element) {
        return /(^|[-_\s])play([-_\s]|$)/i.test(classOf(element) + ' ' + (element.getAttribute('aria-label') || '')) &&
          isBig(element, 16, 16);
      })[0];
      if (button) { button.click(); return true; }
    }
    if (player.tagName === 'VIDEO') Promise.resolve(player.play()).catch(function () {});
    return true;
  }

  /** The largest part of the page that scrolls by itself, for sites where the window does not. */
  function scrollPanel() {
    return all('*', document.body).filter(function (element) {
      return element.scrollHeight > element.clientHeight + 50 &&
        element.clientHeight >= window.innerHeight / 2 && element.clientWidth >= window.innerWidth / 2 &&
        /auto|scroll|overlay/.test(getComputedStyle(element).overflowY);
    }).sort(function (a, b) { return b.scrollHeight - a.scrollHeight; })[0] || null;
  }

  /** Scrolls on, as many sites add videos only then. In steps, as some drop those out of view. */
  function more() {
    var panel = scrollPanel();
    if (panel) panel.scrollTop += panel.clientHeight * 0.9;
    window.scrollBy(0, window.innerHeight * 2);
    return true;
  }

  return { menu: menu, click: click, search: search, page: page, openCard: openCard, play: play, more: more };
})()
