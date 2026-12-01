import { randomUUID } from 'node:crypto';
import { DomainError } from './domain.js';

const categories = ['recommend', 'following', 'research', 'showcase', 'trending'];
const authors = [
  { id: 'research-desk', name: '港股深度投研', badge: '认证投研', color: '#1F6FEB' },
  { id: 'harbor-notes', name: '海港实盘笔记', badge: '港股实盘', color: '#0FA968' },
  { id: 'capital-watch', name: '香江资金观察', badge: '大资金追踪', color: '#D93848' },
  { id: 'dividend-desk', name: '红利防守策略', badge: '股息研究', color: '#C27803' },
];
const seedRows = [
  ['research', '拆解 $HK.00700$ 视频号变现节奏：广告效率继续改善，海外游戏递延流水充裕。对比 $HK.09999$，关注放量突破。', 4, 428],
  ['showcase', '早盘回踩均价线后分批观察 $HK.01810$ 和 $HK.01211$，看看新能源与端侧 AI 的量价配合。附上持仓分布。', 1, 219],
  ['trending', '港股半日成交回升，$HK.00388$ 受成交量弹性驱动，$HK.09988$ 获主动资金回流。九图汇总今日盘口与大单分布。', 9, 612],
  ['research', '组合底仓关注 $HK.00941$ 与 $HK.00005$。现金流、派息率和回购节奏是本周观察重点。', 2, 184],
];
const imageTitles = ['分部营收增速', '毛利率变化', '南向资金净买入', '估值分位', '成交额趋势', '资金流向热力图', '持仓收益分布', '盘口深度', '板块轮动'];
const videoRows = [
  ['海港投研直播间', '腾讯财报核心拆解：AI 广告效率与游戏流水能撑起多少估值空间？', 'HK.00700', 3820, 246, 12, 850000],
  ['新能源汽车前线', '小米产能与毛利率拆解：港股智能硬件链条资金逻辑复盘', 'HK.01810', 2410, 189, 14, 1400000],
  ['中环宏观策略', '恒生科技回升后，南向资金与外资定价权正在发生什么变化？', 'HK.09988', 5190, 412, 16, 1800000],
  ['港股财报显微镜', '比亚迪智驾与出海利润率：观察哪几个分水岭？', 'HK.01211', 1960, 134, 18, 1100000],
  ['本地生活观察', '美团即时零售：配送密度如何影响单均履约成本？', 'HK.03690', 2180, 153, 11, 1000000],
  ['中环宏观策略', '港交所成交弹性：现货成交、衍生品与上市费用如何传导？', 'HK.00388', 1720, 106, 15, 1250000],
  ['零售供应链笔记', '京东自营供应链：库存周转和履约费用透露了什么？', 'HK.09618', 1540, 91, 13, 1500000],
  ['游戏产业观察', '网易游戏管线：长线运营和新品上线如何影响递延收入？', 'HK.09999', 2750, 175, 17, 1650000],
  ['红利防守策略', '中国海油现金流拆解：油价、桶油成本与资本开支如何联动？', 'HK.00883', 1360, 83, 10, 800000],
  ['海港投研直播间', '中国移动算力投资：云收入增长如何传导到自由现金流？', 'HK.00941', 1880, 112, 14, 950000],
  ['港股财报显微镜', '汇丰的净息差和回购：利率变化会先影响哪一项？', 'HK.00005', 1650, 94, 12, 1050000],
  ['游戏产业观察', '腾讯游戏出海专题：不同地区的变现节奏和渠道成本', 'HK.00700', 2910, 208, 15, 1550000],
  ['海港投研直播间', '阿里云专题：AI 推理需求如何转化为收入与利润？', 'HK.09988', 3130, 231, 13, 1300000],
  ['硬件产业笔记', '小米端侧 AI 专题：模型落地与高端机型组合的变化', 'HK.01810', 1930, 118, 11, 1150000],
  ['新能源汽车前线', '比亚迪海外工厂专题：产能爬坡和本地化采购带来的成本变化', 'HK.01211', 2210, 147, 17, 1750000],
];
const videoSeeds = videoRows.map(([author, title, instrumentId, baseLikes, commentCount, seconds, bitrate], index) => ({
  id: `v${index + 1}`, author, title, instrumentId, baseLikes, commentCount, durationMs: seconds * 1000, bitrate,
  coverUrl: `/media/images/video-${index + 1}.jpg`, videoUrl: `/media/videos/roadshow-${index + 1}.mp4`,
}));

function image(index) {
  const height = [720, 1080, 2160][index % 3];
  const stem = `chart-${index}`;
  const path = (variant, dark) => `/media/images/${stem}-${variant}${dark ? '-dark' : ''}.jpg`;
  return {
    title: imageTitles[index % imageTitles.length], subtitle: '海港模拟投研 · 港股市场',
    width: Math.round(height * 16 / 9), height,
    thumbnailUrl: path('thumb', false), originalUrl: path('full', false),
    darkThumbnailUrl: path('thumb', true), darkOriginalUrl: path('full', true),
  };
}

function seedPosts(now, instrumentIds) {
  const available = new Set(instrumentIds);
  return Array.from({ length: 72 }, (_, index) => {
    const [category, original, count, baseLikes] = seedRows[index % seedRows.length];
    const text = index < 4 ? original : `${original}（市场观察 ${index + 1}）`;
    return {
      id: `p${index + 1}`, category, text, author: authors[index % authors.length],
      createdAt: now - (index + 1) * 12 * 60000, baseLikes,
      instrumentIds: [...new Set([...text.matchAll(/\$(HK\.\d{5})\$/g)].map(match => match[1]))].filter(id => available.has(id)),
      images: Array.from({ length: index >= 4 && index % 6 === 5 ? 0 : count }, (_, i) => image((index * 4 + i) % 36)),
    };
  });
}

function paginate(items, params, source) {
  const limit = params.get('limit') ?? '12';
  if (!/^[1-9]\d?$/.test(limit) || Number(limit) > 40) throw new DomainError('INVALID_LIMIT', '每页数量需为 1–40');
  const cursor = params.get('cursor');
  let start = 0;
  if (cursor !== null) {
    const [scope, id] = Buffer.from(cursor, 'base64url').toString('utf8').split('/');
    const position = items.findIndex(item => item.id === id);
    if (scope !== source || position < 0) throw new DomainError('INVALID_CURSOR', '分页位置已失效，请刷新');
    start = position + 1;
  }
  const page = items.slice(start, start + Number(limit));
  const nextCursor = start + page.length < items.length
    ? Buffer.from(`${source}/${page.at(-1).id}`).toString('base64url')
    : null;
  return { items: page, nextCursor };
}

function readText(body, max) {
  const text = typeof body.text === 'string' ? body.text.trim() : '';
  if (text.length === 0 || text.length > max) throw new DomainError('INVALID_COMMUNITY_TEXT', `请输入 1–${max} 字的内容`);
  if (typeof body.requestId !== 'string' || !/^[\w-]{8,100}$/.test(body.requestId)) {
    throw new DomainError('INVALID_COMMUNITY_REQUEST', '请求标识无效');
  }
  return text;
}

const key = (...parts) => parts.join(':');
const viewerKey = user => user?.id ?? 'guest';
const seedComments = {
  p1: [
    { id: 'c1', author: '量化小陈', text: '关注午盘南向资金承接。' },
    { id: 'c2', author: '长线价值派', text: '回购节奏值得持续跟踪。' },
  ],
  p2: [{ id: 'c3', author: '稳健老林', text: '今天成交量放得比较充分。' }],
  p3: [{ id: 'c4', author: '短线观察', text: '板块轮动值得单独观察。' }],
};

export class Community {
  constructor(market) {
    this.market = market;
    this.seeds = seedPosts(market.startedAt, market.instruments().map(item => item.id));
  }

  get state() { return this.market.communityState; }
  save(next) { this.market.saveCommunity(next); }
  posts() { return [...(this.state.posts ?? []), ...this.seeds]; }
  follows(user, authorId) {
    const viewer = viewerKey(user);
    const initial = authorId === authors[0].id || authorId === authors[3].id;
    return this.state.follows?.[key(viewer, authorId)] ?? initial;
  }
  comments(postId) {
    return (seedComments[postId] ?? []).map(comment => ({ ...comment, createdAt: this.market.startedAt - 180000 }))
      .concat((this.state.comments ?? []).filter(comment => comment.postId === postId).map(
        ({ id, author, text, createdAt }) => ({ id, author, text, createdAt }),
      ));
  }
  likeCount(id, baseLikes) {
    return baseLikes + Object.values(this.state.likes?.[id] ?? {}).filter(Boolean).length;
  }
  showPost(post, user) {
    const { baseLikes, requestId, ...publicPost } = post;
    return {
      ...publicPost, following: this.follows(user, post.author.id),
      liked: this.state.likes?.[post.id]?.[viewerKey(user)] === true,
      saved: this.state.saved?.[key(viewerKey(user), post.id)] === true,
      likeCount: this.likeCount(post.id, baseLikes), commentCount: this.comments(post.id).length,
      sharePath: `/api/v1/community/posts/${post.id}`,
    };
  }
  showVideo(video, user) {
    const { baseLikes, ...publicVideo } = video;
    return {
      ...publicVideo, liked: this.state.likes?.[video.id]?.[viewerKey(user)] === true,
      likeCount: this.likeCount(video.id, baseLikes),
    };
  }
  listPosts(params, user) {
    const tab = params.get('tab') ?? 'recommend';
    if (!categories.includes(tab)) throw new DomainError('INVALID_COMMUNITY_TAB', '动态分类无效');
    const items = this.posts().filter(post => {
      if (tab === 'recommend') return true;
      return tab === 'following' ? this.follows(user, post.author.id) : post.category === tab;
    });
    const page = paginate(items, params, tab === 'following' ? `posts-${tab}-${viewerKey(user)}` : `posts-${tab}`);
    return { ...page, items: page.items.map(post => this.showPost(post, user)) };
  }
  listVideos(params, user) {
    const page = paginate(videoSeeds, params, 'videos');
    return { ...page, items: page.items.map(video => this.showVideo(video, user)) };
  }
  publish(body, user) {
    const text = readText(body, 1000);
    const posts = this.state.posts ?? [];
    const previous = posts.find(post => post.author.id === user.id && post.requestId === body.requestId);
    if (previous) {
      if (previous.text !== text) throw new DomainError('COMMUNITY_REQUEST_CONFLICT', '请求标识已用于其他内容', 409);
      return this.showPost(previous, user);
    }
    const instrumentIds = [...new Set([...text.matchAll(/\$(HK\.\d{5})\$/g)].map(match => match[1]))];
    for (const id of instrumentIds) this.market.instrument(id);
    const post = {
      id: randomUUID(), category: 'trending', text, author: { id: user.id, name: user.name, badge: '', color: '#1F6FEB' },
      createdAt: this.market.now(), baseLikes: 0, instrumentIds, images: [], requestId: body.requestId,
    };
    this.save({ ...this.state, posts: [post, ...posts] });
    return this.showPost(post, user);
  }
  addComment(post, body, user) {
    const text = readText(body, 300);
    const comments = this.state.comments ?? [];
    const previous = comments.find(comment => comment.userId === user.id && comment.requestId === body.requestId);
    if (previous) {
      if (previous.text !== text || previous.postId !== post.id) {
        throw new DomainError('COMMUNITY_REQUEST_CONFLICT', '请求标识已用于其他内容', 409);
      }
    } else {
      const comment = { id: randomUUID(), author: user.name, userId: user.id, postId: post.id, text, createdAt: this.market.now(), requestId: body.requestId };
      this.save({ ...this.state, comments: [...comments, comment] });
    }
    return { items: this.comments(post.id) };
  }
  setFlag(kind, id, enabled, user) {
    if (typeof enabled !== 'boolean') throw new DomainError('INVALID_COMMUNITY_FLAG', 'enabled 必须为布尔值');
    const current = this.state[kind] ?? {};
    const flags = kind === 'likes'
      ? { ...current, [id]: { ...current[id], [user.id]: enabled } }
      : { ...current, [key(user.id, id)]: enabled };
    this.save({ ...this.state, [kind]: flags });
  }
  route(path, method, params, body, user) {
    if (path === 'posts') {
      if (method === 'GET') return this.listPosts(params, user);
      if (method === 'POST') return this.publish(body, user);
    }
    if (path === 'videos' && method === 'GET') return this.listVideos(params, user);

    const [collection, id, operation, extra] = path.split('/');
    if (!extra && collection === 'authors' && operation === 'follow' && method === 'PUT') {
      if (!this.posts().some(post => post.author.id === id)) throw new DomainError('NOT_FOUND', '作者不存在', 404);
      this.setFlag('follows', id, body.enabled, user);
      return { authorId: id, following: body.enabled };
    }
    if (!extra && collection === 'posts' && id) {
      const post = this.posts().find(item => item.id === id);
      if (!post) throw new DomainError('NOT_FOUND', '动态不存在', 404);
      if (!operation && method === 'GET') return this.showPost(post, user);
      if (operation === 'comments' && method === 'GET') return { items: this.comments(id) };
      if (operation === 'comments' && method === 'POST') return this.addComment(post, body, user);
      if (method === 'PUT' && (operation === 'like' || operation === 'save')) {
        this.setFlag(operation === 'like' ? 'likes' : 'saved', id, body.enabled, user);
        return this.showPost(post, user);
      }
    }
    if (!extra && collection === 'videos' && operation === 'like' && method === 'PUT') {
      const video = videoSeeds.find(item => item.id === id);
      if (!video) throw new DomainError('NOT_FOUND', '视频不存在', 404);
      this.setFlag('likes', id, body.enabled, user);
      return this.showVideo(video, user);
    }
    throw new DomainError('NOT_FOUND', '接口不存在', 404);
  }
}
