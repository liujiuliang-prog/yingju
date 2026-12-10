
(() => {
'use strict';

const API = window.YJ_API_BASE || '';
const $ = s => document.querySelector(s);
const $$ = s => Array.from(document.querySelectorAll(s));
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const sleep = ms => new Promise(r => setTimeout(r, ms));

const LANGS = [
  {code:'zh', label:'中文', api:'zh'},
  {code:'en', label:'English', api:'en'},
  {code:'ja', label:'日本語', api:'ja'},
  {code:'ko', label:'한국어', api:'ko'}
];

const I18N = {
  zh: {
    '搜索':'搜索','主页':'主页','发现':'发现','库':'库','设置':'设置','支持':'支持',
    '片名、导演、演员均可搜索':'片名、导演、演员均可搜索','您可以搜索一切…':'您可以搜索一切…',
    '猜你口味':'猜你口味','热播电影':'热播电影','热播电视剧':'热播电视剧','热播综艺':'热播综艺',
    '电影口碑榜':'电影口碑榜','剧集口碑榜':'剧集口碑榜','豆瓣电影Top250':'豆瓣电影Top250','IMDb Top250':'IMDb Top250',
    '查看全部':'查看全部','换一批':'换一批','实时热门电影':'实时热门电影','实时热门剧集':'实时热门剧集','实时热门综艺':'实时热门综艺',
    '电影榜单':'电影榜单','电视剧榜单':'电视剧榜单','综艺榜单':'综艺榜单','一周口碑电影':'一周口碑电影','IMDb Top200':'IMDb Top200','实时热门电视':'实时热门电视','华语口碑剧集榜':'华语口碑剧集榜','全球口碑剧集榜':'全球口碑剧集榜','Filmarksおすすめ':'Filmarksおすすめ','国内口碑综艺榜':'国内口碑综艺榜','国外口碑综艺榜':'国外口碑综艺榜','欧美':'欧美','韩国':'韩国','日本':'日本',
    '全部':'全部','电影':'电影','电视剧':'电视剧','综艺':'综艺','排序':'排序','热度':'热度','评分':'评分','年份':'年份','新旧':'新旧',
    '题材':'题材','年代':'年代','语言':'语言','地区':'地区','画质':'画质','观看状态':'观看状态',
    '华语':'华语','简中':'简中','繁中':'繁中','粤语':'粤语','印地语':'印地语','泰语':'泰语','西班牙语':'西班牙语','法语':'法语','德语':'德语','意大利语':'意大利语','俄语':'俄语','亚洲':'亚洲','欧美':'欧美','语言/字幕':'语言/字幕','langTags':'语言','日语':'日语','韩语':'韩语','英语':'英语','其它':'其它','默认':'默认','榜单':'榜单',
    '不限':'不限','未标注':'未标注','喜欢':'喜欢','一般般':'一般般','不喜欢':'不喜欢','已观看':'已观看','未标记':'未标记',
    '清除全部':'清除全部','筛选':'筛选','收起':'收起','完成':'完成','选好后点完成查看结果':'选好后点「完成」查看结果','共':'共','部':'部','条':'条','没有符合条件的结果':'没有符合条件的结果',
    '清空全部':'清空全部','查看结果':'查看结果','共找到':'共找到','第一层：方向与时间':'方向与时间','第二层：空间与文化':'空间与文化','第三层：内容与体验':'内容与体验','近年逐年 · 更早按十年':'近年逐年 · 更早按十年','可多选（并集）':'可多选（并集）','题材交集':'题材交集','当前组合':'当前组合','必须同时满足':'必须同时满足','题材为交集：选中多个必须同时满足':'题材为交集：选中多个必须同时满足','左更早 · 右现在':'左更早 · 右现在','起始年代':'起始年代','结束年代':'结束年代',
    '建议放宽这些条件':'建议放宽这些条件','加载更多':'加载更多','加载中…':'加载中…','暂无数据':'暂无数据',
    '登录':'登录','注册':'注册','账号':'账号','密码':'密码','登录/注册入口':'登录/注册入口',
    '本阶段仅开放入口演示，账号系统尚未接入。当前标记保存在本机浏览器。':'本阶段仅开放入口演示，账号系统尚未接入。当前标记保存在本机浏览器。',
    '帮助与反馈':'帮助与反馈','横版支持遥控器方向键、OK 与 ≡ 快捷菜单；竖版长按海报可直接标记。播放功能本版本不开放。':'横版：按住方向键快速翻页，松手后焦点自动吸附并放大当前居中的影片；选中后按 ≡ 或长按 OK 0.8 秒，用方向键评价。竖版长按海报可直接标记。播放功能本版本不开放。',
    '请先选中一部影片':'请先选中一部影片',
    '播放（规划中）':'播放（规划中）','简介':'简介','为什么推荐':'为什么推荐','详情':'详情','关闭':'关闭',
    '发行时间':'发行时间','导演':'导演','主演':'主演','片花 / 影评':'片花 / 影评','片花 / 影评视频':'片花 / 影评视频','哔哩哔哩片花影评':'哔哩哔哩片花影评','YouTube 片花影评':'YouTube 片花影评','豆瓣影片页':'豆瓣影片页','暂无可嵌入视频，可用下方链接搜索':'暂无可嵌入视频，可用下方链接搜索',
    '设置页沿用基线，当前版本不改动。':'设置页沿用基线，当前版本不改动。','本版本设置维持基线现状':'本版本设置维持基线现状',
    '暂无简介':'暂无简介','没有找到相关作品或人物':'没有找到相关作品或人物','作品':'作品','人物':'人物'
  },
  en: {
    '搜索':'Search','主页':'Home','发现':'Discover','库':'Library','设置':'Settings','支持':'Support',
    '片名、导演、演员均可搜索':'Search titles, directors and cast','您可以搜索一切…':'Search anything…',
    '猜你口味':'For your taste','热播电影':'Trending movies','热播电视剧':'Trending series','热播综艺':'Trending variety',
    '电影口碑榜':'Top rated movies','剧集口碑榜':'Top rated series','豆瓣电影Top250':'Douban Top 250','IMDb Top250':'IMDb Top 250',
    '查看全部':'See all','换一批':'Refresh','实时热门电影':'Trending movies','实时热门剧集':'Trending series','实时热门综艺':'Trending variety',
    '电影榜单':'Movie charts','电视剧榜单':'TV charts','综艺榜单':'Variety charts','一周口碑电影':'Weekly acclaimed movies','IMDb Top200':'IMDb Top 200','实时热门电视':'Trending TV','华语口碑剧集榜':'Acclaimed Chinese series','全球口碑剧集榜':'Acclaimed series worldwide','Filmarksおすすめ':'Filmarks recommendations','国内口碑综艺榜':'Acclaimed domestic variety','国外口碑综艺榜':'Acclaimed global variety','欧美':'Western','韩国':'Korean','日本':'Japanese','美加':'US & Canada','拉美':'Latin America','东南亚':'Southeast Asia','印度':'India',
    '全部':'All','电影':'Movies','电视剧':'TV','综艺':'Variety','排序':'Sort','热度':'Popularity','评分':'Rating','年份':'Year','新旧':'Newest',
    '题材':'Genres','年代':'Years','语言':'Language','地区':'Region','画质':'Quality','观看状态':'Watch status',
    '华语':'Chinese','简中':'Simplified Chinese','繁中':'Traditional Chinese','粤语':'Cantonese','印地语':'Hindi','泰语':'Thai','西班牙语':'Spanish','法语':'French','德语':'German','意大利语':'Italian','俄语':'Russian','亚洲':'Asian','欧美':'Western','语言/字幕':'Language / Subtitles','langTags':'Language','日语':'Japanese','韩语':'Korean','英语':'English','其它':'Other','默认':'Default','榜单':'Charts',
    '不限':'Any','未标注':'Unknown','喜欢':'Like','一般般':'So-so','不喜欢':'Dislike','已观看':'Watched','未标记':'Unmarked',
    '清除全部':'Clear all','筛选':'Filters','收起':'Close','完成':'Apply','选好后点完成查看结果':'Select your filters, then tap Apply to see results','共':'Total','部':'titles','条':'items','没有符合条件的结果':'No matching titles',
    '清空全部':'Clear all','查看结果':'View results','共找到':'Found','第一层：方向与时间':'Direction & time','第二层：空间与文化':'Space & culture','第三层：内容与体验':'Content & experience','近年逐年 · 更早按十年':'Recent by year · earlier by decade','可多选（并集）':'Multiple allowed (union)','题材交集':'Genre intersection','当前组合':'Current combo','必须同时满足':'all must match','题材为交集：选中多个必须同时满足':'Genres use AND: selected genres must all match','左更早 · 右现在':'earlier ← → now','起始年代':'From year','结束年代':'To year',
    '建议放宽这些条件':'Try relaxing','加载更多':'Load more','加载中…':'Loading…','暂无数据':'No data',
    '登录':'Sign in','注册':'Sign up','账号':'Account','密码':'Password','登录/注册入口':'Sign in / Sign up',
    '本阶段仅开放入口演示，账号系统尚未接入。当前标记保存在本机浏览器。':'This is an entry demo. Accounts are not connected; marks are stored in this browser.',
    '帮助与反馈':'Help & feedback','横版支持遥控器方向键、OK 与 ≡ 快捷菜单；竖版长按海报可直接标记。播放功能本版本不开放。':'Landscape: hold a D-pad key to scroll fast, release to snap and enlarge the card nearest center; then press ≡ or hold OK for 0.8s to rate with the D-pad. Portrait: long-press a poster to rate. Playback is not available.',
    '请先选中一部影片':'Please select a title first',
    '播放（规划中）':'Play (coming soon)','简介':'Synopsis','为什么推荐':'Why recommended','详情':'Details','关闭':'Close',
    '发行时间':'Release date','导演':'Director','主演':'Cast','片花 / 影评':'Trailers & reviews','片花 / 影评视频':'Trailer / review','哔哩哔哩片花影评':'Bilibili trailers & reviews','YouTube 片花影评':'YouTube trailers & reviews','豆瓣影片页':'Douban page','暂无可嵌入视频，可用下方链接搜索':'No embeddable video; try the links below',
    '设置页沿用基线，当前版本不改动。':'Settings keep the baseline and are unchanged.','本版本设置维持基线现状':'Settings keep the baseline',
    '暂无简介':'No synopsis','没有找到相关作品或人物':'No titles or people found','作品':'Titles','人物':'People'
  },
  ja: {
    '搜索':'検索','主页':'ホーム','发现':'発見','库':'ライブラリ','设置':'設定','支持':'サポート',
    '片名、导演、演员均可搜索':'作品名・監督・俳優を検索','您可以搜索一切…':'すべてを検索…',
    '猜你口味':'あなたへのおすすめ','热播电影':'人気映画','热播电视剧':'人気ドラマ','热播综艺':'人気バラエティ',
    '电影口碑榜':'映画ランキング','剧集口碑榜':'ドラマランキング','豆瓣电影Top250':'豆瓣映画Top250','IMDb Top250':'IMDb Top250',
    '查看全部':'すべて見る','换一批':'更新','实时热门电影':'人気映画','实时热门剧集':'人気ドラマ','实时热门综艺':'人気バラエティ',
    '电影榜单':'映画ランキング','电视剧榜单':'ドラマランキング','综艺榜单':'バラエティランキング','一周口碑电影':'今週の話題映画','IMDb Top200':'IMDb Top 200','实时热门电视':'人気テレビ','华语口碑剧集榜':'華語ドラマ人気榜','全球口碑剧集榜':'世界のドラマ人気榜','Filmarksおすすめ':'Filmarksおすすめ','国内口碑综艺榜':'国内バラエティ人気榜','国外口碑综艺榜':'海外バラエティ人気榜','欧美':'欧米','韩国':'韓国','日本':'日本','美加':'米加','拉美':'ラテンアメリカ','东南亚':'東南アジア','印度':'インド',
    '全部':'すべて','电影':'映画','电视剧':'ドラマ','综艺':'バラエティ','排序':'並び替え','热度':'人気','评分':'評価','年份':'年','新旧':'新着',
    '题材':'ジャンル','年代':'年代','语言':'言語','地区':'地域','画质':'画質','观看状态':'視聴状態',
    '华语':'中国語','简中':'簡体中国語','繁中':'繁体中国語','粤语':'広東語','印地语':'ヒンディー語','泰语':'タイ語','西班牙语':'スペイン語','法语':'フランス語','德语':'ドイツ語','意大利语':'イタリア語','俄语':'ロシア語','亚洲':'アジア','欧美':'欧米','语言/字幕':'言語/字幕','langTags':'言語','日语':'日本語','韩语':'韓国語','英语':'英語','其它':'その他','默认':'既定','榜单':'ランキング',
    '不限':'指定なし','未标注':'未記載','喜欢':'好き','一般般':'普通','不喜欢':'嫌い','已观看':'視聴済み','未标记':'未登録',
    '清除全部':'すべて解除','筛选':'絞り込み','收起':'閉じる','完成':'適用','选好后点完成查看结果':'条件を選んで「適用」を押すと結果が表示されます','共':'合計','部':'作品','条':'件','没有符合条件的结果':'条件に合う作品がありません',
    '清空全部':'すべて解除','查看结果':'結果を見る','共找到':'該当','第一层：方向与时间':'種類と年代','第二层：空间与文化':'地域と言語','第三层：内容与体验':'ジャンル','近年逐年 · 更早按十年':'近年は年単位 · 以前は10年単位','可多选（并集）':'複数選択可（和集合）','题材交集':'ジャンルは積集合','当前组合':'現在の組み合わせ','必须同时满足':'すべて満たす必要あり','题材为交集：选中多个必须同时满足':'ジャンルはAND：選択したジャンルをすべて満たします','左更早 · 右现在':'左が古い · 右が現在','起始年代':'開始年','结束年代':'終了年',
    '建议放宽这些条件':'条件を緩める','加载更多':'もっと見る','加载中…':'読み込み中…','暂无データ':'データなし',
    '登录':'ログイン','注册':'登録','账号':'アカウント','密码':'パスワード','登录/注册入口':'ログイン／登録',
    '本阶段仅开放入口演示，账号系统尚未接入。当前标记保存在本机浏览器。':'この段階では入口のみ。アカウント未接続、評価はこのブラウザに保存されます。',
    '帮助与反馈':'ヘルプとフィードバック','横版支持遥控器方向键、OK 与 ≡ 快捷菜单；竖版长按海报可直接标记。播放功能本版本不开放。':'横画面：方向キーを押し続けると高速スクロール、離すと中央の作品にフォーカス。≡ または OK 長押しで方向キー評価。縦画面は海报長押しで評価。再生は未対応です。',
    '请先选中一部影片':'先に作品を選択してください',
    '播放（规划中）':'再生（予定）','简介':'あらすじ','为什么推荐':'おすすめ理由','详情':'詳細','关闭':'閉じる',
    '发行时间':'公開日','导演':'監督','主演':'出演','片花 / 影评':'予告・レビュー','片花 / 影评视频':'予告・レビュー動画','哔哩哔哩片花影评':'Bilibili 予告・レビュー','YouTube 片花影评':'YouTube 予告・レビュー','豆瓣影片页':'豆瓣 作品ページ','暂无可嵌入视频，可用下方链接搜索':'埋め込み動画なし。下のリンクで検索してください',
    '设置页沿用基线，当前版本不改动。':'設定は基线のまま変更しません。','本版本设置维持基线现状':'設定は現状維持',
    '暂无简介':'あらすじなし','没有找到相关作品或人物':'作品や人物が見つかりません','作品':'作品','人物':'人物'
  },
  ko: {
    '搜索':'검색','主页':'홈','发现':'발견','库':'라이브러리','设置':'설정','支持':'지원',
    '片名、导演、演员均可搜索':'제목, 감독, 배우 검색','您可以搜索一切…':'모든 항목 검색…',
    '猜你口味':'취향 추천','热播电影':'인기 영화','热播电视剧':'인기 드라마','热播综艺':'인기 예능',
    '电影口碑榜':'영화 평점榜','剧集口碑榜':'드라마 평점榜','豆瓣电影Top250':'더우반 영화 Top250','IMDb Top250':'IMDb Top250',
    '查看全部':'전체 보기','换一批':'새로고침','实时热门电影':'인기 영화','实时热门剧集':'인기 드라마','实时热门综艺':'인기 예능',
    '电影榜单':'영화 순위','电视剧榜单':'드라마 순위','综艺榜单':'예능 순위','一周口碑电影':'주간 화제 영화','IMDb Top200':'IMDb Top 200','实时热门电视':'실시간 인기 TV','华语口碑剧集榜':'중화권 드라마 순위','全球口碑剧集榜':'세계 드라마 순위','Filmarksおすすめ':'Filmarks 추천','国内口碑综艺榜':'국내 예능 순위','国外口碑综艺榜':'해외 예능 순위','欧美':'서양','韩国':'한국','日本':'일본','美加':'미국·캐나다','拉美':'라틴아메리카','东南亚':'동남아시아','印度':'인도',
    '全部':'전체','电影':'영화','电视剧':'드라마','综艺':'예능','排序':'정렬','热度':'인기','评分':'평점','年份':'연도','新旧':'최신순',
    '题材':'장르','年代':'연도','语言':'언어','地区':'지역','画质':'화질','观看状态':'시청 상태',
    '华语':'중국어','简中':'간체 중국어','繁中':'번체 중국어','粤语':'광둥어','印地语':'힌디어','泰语':'태국어','西班牙语':'스페인어','法语':'프랑스어','德语':'독일어','意大利语':'이탈리아어','俄语':'러시아어','亚洲':'아시아','欧美':'서양','语言/字幕':'언어/자막','langTags':'언어','日语':'일본어','韩语':'한국어','英语':'영어','其它':'기타','默认':'기본','榜单':'차트',
    '不限':'전체','未标注':'미기재','喜欢':'좋아요','一般般':'보통','不喜欢':'싫어요','已观看':'시청 완료','未标记':'미등록',
    '清除全部':'모두 지우기','筛选':'필터','收起':'닫기','完成':'적용','选好后点完成查看结果':'조건을 선택한 뒤 「적용」을 눌러 결과를 보세요','共':'총','部':'편','条':'건','没有符合条件的结果':'조건에 맞는 결과가 없습니다',
    '清空全部':'모두 지우기','查看结果':'결과 보기','共找到':'검색 결과','第一层：方向与时间':'유형과 연도','第二层：空间与文化':'지역과 언어','第三层：内容与体验':'장르','近年逐年 · 更早按十年':'최근은 연도별 · 이전은 10년 단위','可多选（并集）':'복수 선택 가능 (합집합)','题材交集':'장르 교집합','当前组合':'현재 조합','必须同时满足':'모두 충족해야 함','题材为交集：选中多个必须同时满足':'장르는 AND: 선택한 장르를 모두 충족해야 합니다','左更早 · 右现在':'왼쪽은 과거 · 오른쪽은 현재','起始年代':'시작 연도','结束年代':'종료 연도',
    '建议放宽这些条件':'조건 완화 제안','加载更多':'더 보기','加载中…':'불러오는 중…','暂无数据':'데이터 없음',
    '登录':'로그인','注册':'회원가입','账号':'계정','密码':'비밀번호','登录/注册入口':'로그인 / 회원가입',
    '本阶段仅开放入口演示，账号系统尚未接入。当前标记保存在本机浏览器。':'현재는入口 데모입니다. 계정 미연결, 표시는 이 브라우저에 저장됩니다.',
    '帮助与反馈':'도움말 및 피드백','横版支持遥控器方向键、OK 与 ≡ 快捷菜单；竖版长按海报可直接标记。播放功能本版本不开放。':'가로 모드: 방향키를 길게 눌러 빠르게 넘기고 손을 떼면 가운데 작품에 초점. ≡ 또는 OK 길게 누르기로 방향키 평가. 세로 모드는 포스터 길게 눌러 평가. 재생은 제공되지 않습니다.',
    '请先选中一部影片':'먼저 작품을 선택해 주세요',
    '播放（规划中）':'재생 (예정)','简介':'줄거리','为什么推荐':'추천 이유','详情':'상세','关闭':'닫기',
    '发行时间':'개봉일','导演':'감독','主演':'출연','片花 / 影评':'예고편 / 리뷰','片花 / 影评视频':'예고편 / 리뷰 영상','哔哩哔哩片花影评':'Bilibili 예고편 / 리뷰','YouTube 片花影评':'YouTube 예고편 / 리뷰','豆瓣影片页':'더우반 작품 페이지','暂无可嵌入视频，可用下方链接搜索':'삽입 가능한 영상이 없습니다. 아래 링크를 이용하세요',
    '设置页沿用基线，当前版本不改动。':'설정은 기존 상태를 유지합니다.','本版本设置维持基线现状':'설정 현상 유지',
    '暂无简介':'줄거리 없음','没有找到相关作品或人物':'작품이나 인물을 찾을 수 없습니다','作品':'작품','人物':'인물'
  }
};

/* 登录原型文案：独立于内容字典，避免改动四语大表 */
const AUTH_TEXT = {
  zh:{ '登录':'登录','注册':'注册','用户名':'用户名','密码':'密码','确认密码':'确认密码','邮箱（选填）':'邮箱（选填）',
       '退出登录':'退出登录','账号':'账号','已登录':'已登录','处理中…':'处理中…','操作失败':'操作失败',
       '请输入用户名和密码':'请输入用户名和密码','两次输入的密码不一致':'两次输入的密码不一致',
       '原型账号：标记会保存到云端；登录后会把本机标记合并到账号。':'原型账号：标记会保存到云端；登录后会把本机标记合并到账号。',
       '已登录，本机标记已合并到账号':'已登录，本机标记已合并到账号','注册成功，本机标记已合并到账号':'注册成功，本机标记已合并到账号','已退出登录':'已退出登录',
       '云端同步失败，已保留本机标记':'云端同步失败，已保留本机标记','云端标记加载失败':'云端标记加载失败',
       '会话已过期，请重新登录':'会话已过期，请重新登录',
       '推荐说明':'仅凭冷启动测试和短时间互动，我还不足以理解您的口味。随着我对您了解加深，我们会推荐更让您喜欢满意的影视作品。请注册成会员，并对打开的作品打上您的标记：喜欢 / 不喜欢 / 一般般，让我知道您的偏好。',
       '立即注册':'立即注册','继续标记':'继续标记' },
  en:{ '登录':'Sign in','注册':'Sign up','用户名':'Username','密码':'Password','确认密码':'Confirm password','邮箱（选填）':'Email (optional)',
       '退出登录':'Sign out','账号':'Account','已登录':'Signed in','处理中…':'Working…','操作失败':'Failed',
       '请输入用户名和密码':'Enter username and password','两次输入的密码不一致':'Passwords do not match',
       '原型账号：标记会保存到云端；登录后会把本机标记合并到账号。':'Prototype: marks are saved in the cloud; local marks merge after sign-in.',
       '已登录，本机标记已合并到账号':'Signed in; local marks merged','注册成功，本机标记已合并到账号':'Registered; local marks merged','已退出登录':'Signed out',
       '云端同步失败，已保留本机标记':'Cloud sync failed; local marks kept','云端标记加载失败':'Failed to load cloud marks',
       '会话已过期，请重新登录':'Session expired; please sign in again',
       '推荐说明':'A short cold-start quiz and a few interactions are not enough for me to understand your taste. As I learn more about you, recommendations will get closer to what you enjoy. Please register and mark the works you open: Like / Dislike / So-so, so I can learn your preferences.',
       '立即注册':'Sign up','继续标记':'Keep marking' },
  ja:{ '登录':'ログイン','注册':'登録','用户名':'ユーザー名','密码':'パスワード','确认密码':'パスワード確認','邮箱（选填）':'メール（任意）',
       '退出登录':'ログアウト','账号':'アカウント','已登录':'ログイン中','处理中…':'処理中…','操作失败':'失敗',
       '请输入用户名和密码':'ユーザー名とパスワードを入力してください','两次输入的密码不一致':'パスワードが一致しません',
       '原型账号：标记会保存到云端；登录后会把本机标记合并到账号。':'プロトタイプ：評価はクラウドに保存され、ログイン後にローカルの評価を統合します。',
       '已登录，本机标记已合并到账号':'ログイン完了、ローカル評価を統合しました','注册成功，本机标记已合并到账号':'登録完了、ローカル評価を統合しました','已退出登录':'ログアウトしました',
       '云端同步失败，已保留本机标记':'同期失敗、ローカル評価は保持されます','云端标记加载失败':'クラウド評価の読み込みに失敗',
       '会话已过期，请重新登录':'セッション切れ、再ログインしてください',
       '推荐说明':'短い初期診断と少しの操作だけでは、あなたの好みを十分に理解できません。理解が深まるほど、より満足できる作品をご提案します。会員登録のうえ、開いた作品に「好き / 嫌い / ふつう」の印をつけてください。',
       '立即注册':'会員登録','继续标记':'引き続き評価' },
  ko:{ '登录':'로그인','注册':'회원가입','用户名':'사용자 이름','密码':'비밀번호','确认密码':'비밀번호 확인','邮箱（选填）':'이메일 (선택)',
       '退出登录':'로그아웃','账号':'계정','已登录':'로그인됨','处理中…':'처리 중…','操作失败':'실패',
       '请输入用户名和密码':'사용자 이름과 비밀번호를 입력하세요','两次输入的密码不一致':'비밀번호가 일치하지 않습니다',
       '原型账号：标记会保存到云端；登录后会把本机标记合并到账号。':'프로토타입: 표시는 클라우드에 저장되며 로그인 후 로컬 표시가 계정에 병합됩니다.',
       '已登录，本机标记已合并到账号':'로그인 완료, 로컬 표시 병합됨','注册成功，本机标记已合并到账号':'가입 완료, 로컬 표시 병합됨','已退出登录':'로그아웃되었습니다',
       '云端同步失败，已保留本机标记':'클라우드 동기화 실패, 로컬 표시 유지','云端标记加载失败':'클라우드 표시 불러오기 실패',
       '会话已过期，请重新登录':'세션 만료, 다시 로그인하세요',
       '推荐说明':'짧은 초기 진단과 잠깐의 활동만으로는 취향을 충분히 이해할 수 없습니다. 더 알아갈수록 더 만족스러운 작품을 추천해 드립니다. 회원으로 가입하신 뒤 열어본 작품에 좋아요 / 싫어요 / 보통 표시를 남겨 주세요.',
       '立即注册':'회원 가입','继续标记':'계속 표시하기' }
};
function at(s){ return (AUTH_TEXT[state.lang.code]||AUTH_TEXT.zh)[s] || (AUTH_TEXT.zh[s]||s); }
function loadAuthUser(){
  try{ return JSON.parse(localStorage.getItem('yj_auth_user')||'null'); }catch(e){ return null; }
}

const state = {
  mode:'tv', page:'home', prevPage:'home', lang:LANGS[0],
  boardTab:'hot_movie', boardCache:{}, cardCache:{},
  boardFilter:{region:'all', sort:'hot'}, chartPick:{}, chartIndex:null, chartMeta:{},
  marks:loadMarks(), menu:{open:false, items:[], card:null, from:'card'},
  filters:defaultFilters(), filterDraft:null, filterOpen:false, filterPage:0, filterSeq:0,
  previewSeq:0, previewTimer:null, sortSeq:0,
  genreOptions:{movie:[], series:[], variety:[]},
  auth:{token:localStorage.getItem('yj_auth_token')||'', user:loadAuthUser()},
  searchQuery:'', lastFocus:null, suppressClick:false,
  /* 焦点牵引：按住方向键高速滑动，松手吸附中心；≡ / 长按 OK 需焦点稳定 0.5s */
  fastScrolling:false, focusSettledAt:0, kbMode:true,
  holdTimer:null, holdDir:null, okHoldTimer:null, okLongPressed:false
};

const BOARDS = [
  {key:'taste', titleKey:'猜你口味', kind:'taste'},
  {key:'hot_movie', titleKey:'热播电影', kind:'hot', group:'movie_hot'},
  {key:'hot_tv', titleKey:'热播电视剧', kind:'hot', group:'series_hot'},
  {key:'hot_variety', titleKey:'热播综艺', kind:'hot', group:'variety_hot'},
  {key:'rank_movie', titleKey:'电影口碑榜', kind:'chart'},
  {key:'rank_tv', titleKey:'剧集口碑榜', kind:'chart'},
  {key:'douban_top250', titleKey:'豆瓣电影Top250', kind:'chart'},
  {key:'imdb_top250', titleKey:'IMDb Top250', kind:'chart'}
];
// 六个标签页（单选）：三个热播 + 三个榜单。榜单页内部再单选具体榜单。
const BOARD_TABS = [
  {key:'hot_movie', titleKey:'热播电影', kind:'hot', group:'movie_hot'},
  {key:'hot_tv', titleKey:'热播电视剧', kind:'hot', group:'series_hot'},
  {key:'hot_variety', titleKey:'热播综艺', kind:'hot', group:'variety_hot'},
  {key:'chart_movie', titleKey:'电影榜单', kind:'chart'},
  {key:'chart_tv', titleKey:'电视剧榜单', kind:'chart'},
  {key:'chart_variety', titleKey:'综艺榜单', kind:'chart'}
];
// 各榜单标签页内部的候选项；顺序即显示顺序，第一项为无语言上下文时的缺省。
const CHART_PICKS = {
  chart_movie:[['hot_movie','实时热门电影'],['week_movie','一周口碑电影'],['douban_top250','豆瓣电影Top250'],['imdb_top200','IMDb Top200']],
  chart_tv:[['hot_tv','实时热门电视'],['rank_tv_cn','华语口碑剧集榜'],['rank_tv_global','全球口碑剧集榜'],['rank_tv_filmarks','Filmarksおすすめ']],
  chart_variety:[['rank_variety_cn','国内口碑综艺榜'],['rank_variety_world','国外口碑综艺榜']]
};
const TV_BOARD_KEYS = BOARD_TABS.map(x=>x.key);
const MOBILE_ROWS = ['taste','hot_movie','hot_tv','hot_variety','rank_movie','douban_top250','imdb_top250'];
// 语言矩阵 14 桶：华语3 + 亚洲4 + 欧美6 + 其它1。取消地区维度，用语言事实绕开地区分类。
// 分组仅用于排版（华语/亚洲/欧美/其它），值直接下推 langTags，后端按 lang_tags 做 OR 匹配。
const LANG_MATRIX = [
  {group:'华语', items:[['简中','hans'],['繁中','hant'],['粤语','yue']]},
  {group:'亚洲', items:[['日语','ja'],['韩语','ko'],['印地语','hi'],['泰语','th']]},
  {group:'欧美', items:[['英语','en'],['西班牙语','es'],['法语','fr'],['德语','de'],['意大利语','it'],['俄语','ru']]},
  {group:'其它', items:[['其它','other']]}
];
const LANG_MATRIX_CODES = LANG_MATRIX.flatMap(g=>g.items.map(x=>x[1]));
const QUALITY_RANK = {'4K':4,'1080p':3,'720p':2,'其他':1};
// 年代离散档位：近年一年一档（2020-2026），1960-2019 每十年一档，1960 前为「更早」。
// 滑块索引直接映射到 [lo,hi]，与后端 yearBands 区间同构，不做二次换算。
const YEAR_STOPS = [
  [[],'不限'],
  [[2026,2026],'2026'],[[2025,2025],'2025'],[[2024,2024],'2024'],[[2023,2023],'2023'],
  [[2022,2022],'2022'],[[2021,2021],'2021'],[[2020,2020],'2020'],
  [[2010,2019],'2010s'],[[2000,2009],'2000s'],[[1990,1999],'1990s'],
  [[1980,1989],'1980s'],[[1970,1979],'1970s'],[[1960,1969],'1960s'],
  [[1900,1959],'更早']
];

function defaultFilters(){
  // 年代改为上/下限双滑块：yearRange=[lo,hi]，空表示不限。yearBands 保留兼容旧 TV 端。
  return {type:'all',sort:'hot',genres:[],yearRange:[],yearBands:[],langTags:[],rating:6.0,quality:[],watched:'all'};
}
function loadMarks(key){
  try{ return JSON.parse(localStorage.getItem(key||'yj_marks_v3')||'{}') || {}; }catch(e){ return {}; }
}
function saveMarks(key){
  try{ localStorage.setItem(key||'yj_marks_v3', JSON.stringify(state.marks)); }catch(e){}
}
function t(s){ return (I18N[state.lang.code]||I18N.zh)[s] || (I18N.zh[s]||s); }
function markKey(c){
  const id = c && (c._id ?? c.id ?? c.tmdb_id ?? c.work_id);
  const type = c && (c._type || c.work_type || c.type || 'movie');
  return type + ':' + id;
}
function toast(msg){
  const el=$('#toast'); el.textContent=msg; el.classList.add('on');
  clearTimeout(toast._t); toast._t=setTimeout(()=>el.classList.remove('on'),1800);
}
function setLang(code){
  const l=LANGS.find(x=>x.code===code)||LANGS[0];
  const changed=l.code!==state.lang.code;
  state.lang=l;
  // 榜单缺省值随语言切换；首次初始化也要建立缺省
  if(changed||!Object.keys(state.chartPick||{}).length)resetChartPicks();
  try{localStorage.setItem('yj_ui_lang',l.code)}catch(e){}
  document.documentElement.lang=l.code;
  $('#lang-label').textContent=l.label;
  $$('#lang-menu button').forEach(b=>b.classList.toggle('on',b.dataset.code===l.code));
  $$('[data-i18n]').forEach(el=>{const k=el.dataset.i18n; if(el.tagName==='INPUT')el.placeholder=t(k); else el.textContent=t(k);});
  renderAll();
}
function detectMode(){
  const q=new URLSearchParams(location.search).get('mode');
  if(q==='tv'||q==='mobile')return q;
  const mobileUA=/Android|iPhone|iPad|iPod|Mobile|Silk|Kindle/i.test(navigator.userAgent);
  return (mobileUA || innerHeight>innerWidth*1.12 || innerWidth<760) ? 'mobile' : 'tv';
}
function applyMode(){
  state.mode=detectMode();
  $('#app').classList.toggle('tv',state.mode==='tv');
  $('#app').classList.toggle('mobile',state.mode==='mobile');
}

async function api(path, options={}){
  let url = path.startsWith('http') ? path : API + path;
  url += (url.includes('?')?'&':'?') + 'lang=' + encodeURIComponent(state.lang.api);
  if(state.auth.token && path.indexOf('/v1/user/')>=0){
    url += '&token=' + encodeURIComponent(state.auth.token);
  }
  for(let i=0;i<2;i++){
    try{
      const res=await fetch(url,options);
      if(res.ok)return await res.json();
      if(i===0 && (res.status>=500||res.status===429)){await sleep(350);continue;}
      throw new Error('HTTP '+res.status);
    }catch(e){
      if(i===1)throw e;
      await sleep(250);
    }
  }
}
function post(path,body){
  const b={...(body||{})};
  if(state.auth.token && path.indexOf('/v1/auth/')!==0) b.token=state.auth.token;
  return api(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b)});
}
function num(v){ const n=parseFloat(v); return Number.isFinite(n)?n:null; }

function normCard(x={}){
  let type=x.work_type||x.type||'movie';
  if(type==='anime')type='movie';
  let id=x.id??x.tmdb_id??x.work_id??'';
  const rating=num(x.rating ?? x.vote_avg ?? (x.score5!=null?num(x.score5)*2:null));
  const c={
    ...x, _id:String(id), _type:type,
    title:x.title||x.name||x.original_title||x.title_orig||'未命名',
    original_title:x.original_title||x.title_orig||'',
    poster:x.poster||x.poster_url||null,
    backdrop:x.backdrop||x.backdrop_url||null,
    rating:rating,
    rating_source:x.rating_source||x.score_source||'',
    genres:Array.isArray(x.genres)?x.genres:(typeof x.genres==='string'?x.genres.split(','):[]),
    regions:x.regions||x.country_names||x.countries||[],
    languages:x.languages||x.langs||(x.lang?[x.lang]:[]),
    quality:Array.isArray(x.quality)?x.quality:[],
    synopsis:x.synopsis||x.overview||'',
    year:num(x.year)||null,
    popularity:num(x.popularity)||0
  };
  c._key=markKey(c);
  state.cardCache[c._key]=c;
  return c;
}
function scoreText(c){
  if(c.rating==null || c.rating<=0)return '';
  return c.rating.toFixed(1);
}
function highQuality(c){
  const qs=(c.quality||[]).filter(Boolean);
  if(!qs.length)return '';
  return qs.slice().sort((a,b)=>(QUALITY_RANK[b]||0)-(QUALITY_RANK[a]||0))[0];
}
function markState(c){ return state.marks[c._key]||null; }

/* ---------- 登录原型：账号态与云端标记 ---------- */
const RATING_TO_STATE={like:'want_watch',dislike:'not_watch','so-so':'neutral'};
const STATE_TO_RATING={want_watch:'like',not_watch:'dislike',neutral:'so-so'};
function isAuthed(){ return !!(state.auth.token && state.auth.user); }
function saveAuth(token,user,persist=true){
  state.auth={token:token||'',user:user||null};
  if(persist){
    try{localStorage.setItem('yj_auth_token',state.auth.token)}catch(e){}
    try{localStorage.setItem('yj_auth_user',JSON.stringify(state.auth.user||{}))}catch(e){}
  }
  updateAuthUI();
}
function clearAuth(){
  state.auth={token:'',user:null};
  try{localStorage.removeItem('yj_auth_token')}catch(e){}
  try{localStorage.removeItem('yj_auth_user')}catch(e){}
  updateAuthUI();
}
function updateAuthUI(){
  const btn=$('#login-btn'); if(!btn)return;
  btn.textContent=isAuthed()?state.auth.user.username:t('登录');
  btn.title=isAuthed()?(at('已登录')+'：'+state.auth.user.username):at('登录/注册入口');
}
function backendWorkId(c){
  const raw=String((c&&(c._id??c.id??c.tmdb_id))||'');
  const id=Math.abs(parseInt(raw,10)||0);
  if(!id)return 0;
  return (c&&(c._type==='series'||c._type==='variety')) ? -id : id;
}
async function syncMarkRemote(card,mark){
  if(!isAuthed())return;
  const mid=backendWorkId(card); if(!mid)return;
  const body={movie_id:mid,rating:(mark&&mark.rating)||null,watched:!!(mark&&mark.watched),scene:'detail'};
  try{ await post('/v1/user/marks/full',body); }
  catch(e){ toast(at('云端同步失败，已保留本机标记')); }
}
async function loadRemoteMarks(){
  if(!isAuthed())return;
  let d=null;
  try{ d=await api('/v1/user/marks/full'); }
  catch(e){ toast(at('云端标记加载失败')); return; }
  const items=Array.isArray(d)?d:(d.items||[]);
  const next={};
  for(const r of items.slice(0,160)){
    const mid=Number(r.movie_id)||0; if(!mid)continue;
    let type=mid<0?'series':'movie';
    let key=type+':'+Math.abs(mid);
    let card=(state.marks[key]&&state.marks[key].card)||null;
    if(!card){
      try{
        const det=await api('/v1/movies/'+mid);
        card=normCard(det);
        const wt=det&&det.content_model&&det.content_model.work_type;
        if(wt&&wt!=='movie')card._type=wt;
        card._id=String(Math.abs(mid));
        card._key=markKey(card);
        key=card._key;
        state.cardCache[key]=card;
      }catch(e){continue;}
    }
    const rating=STATE_TO_RATING[r.state]||null;
    const watched=!!r.watched || r.state==='watched';
    if(!rating&&!watched)continue;
    next[key]={card,rating,watched,updated_at:Date.now()};
  }
  state.marks=next; saveMarks();
}
async function mergeGuestMarks(guest){
  for(const m of Object.values(guest||{})){
    if(m&&m.card)await syncMarkRemote(m.card,m);
  }
}
async function restoreSession(){
  const token=state.auth.token; if(!token)return;
  try{
    const u=await api('/v1/auth/session?token='+encodeURIComponent(token));
    saveAuth(token,u,false);
    await loadRemoteMarks();
  }catch(e){
    clearAuth();
    toast(at('会话已过期，请重新登录'));
  }
}
function badgeText(c){
  const m=markState(c); if(!m)return '';
  if(m.rating==='like')return '喜欢';
  if(m.rating==='dislike')return '不喜欢';
  if(m.rating==='so-so')return '一般般';
  if(m.watched)return '已观看';
  return '';
}
function cardHTML(c, opts={}){
  const key=c._key||markKey(c), rank=opts.rank;
  const img=c.poster?`<img src="${esc(c.poster)}" alt="" loading="lazy" decoding="async">`:'';
  const title=esc(c.title), sc=scoreText(c), q=highQuality(c), badge=badgeText(c);
  return `<article class="card focusable" tabindex="0" role="button" data-card-key="${esc(key)}" aria-label="${title}">
    <div class="poster">${img}<div class="fallback">${title}</div>
      ${rank?`<span class="tag left">NO.${rank}</span>`:''}
      ${q?`<span class="tag right">${esc(q)}</span>`:''}
      ${badge?`<span class="tag mark">${esc(badge)}</span>`:''}
    </div>
    <div class="title">${title}</div>
    <div class="meta">${c.year?`<span>${c.year}</span>`:''}${sc?`<span class="score">★ ${sc}</span>`:''}<span>${esc((c._type==='series'?'剧集':c._type==='variety'?'综艺':'电影'))}</span></div>
  </article>`;
}
function bindCards(root){
  $$('.card',root).forEach(el=>{
    const key=el.dataset.cardKey, c=state.cardCache[key];
    if(!c)return;
    el.addEventListener('click',()=>{if(state.suppressClick){state.suppressClick=false;return;}openDetail(c);});
    el.addEventListener('contextmenu',e=>{e.preventDefault();openCardMenu(c,el);});
    // 悬停态(Hover)：Web 鼠标 / 未来空鼠指针；与焦点态(Focus) 分开维护
    el.addEventListener('mouseenter',()=>el.classList.add('hovered'));
    el.addEventListener('mouseleave',()=>el.classList.remove('hovered'));
    let ptr;
    el.addEventListener('pointerdown',()=>{
      state.kbMode=false;
      if(state.mode!=='mobile')return;
      ptr=setTimeout(()=>{state.suppressClick=true;openCardMenu(c,el);},450);
    });
    const clear=()=>{if(ptr){clearTimeout(ptr);ptr=null;}};
    el.addEventListener('pointerup',clear); el.addEventListener('pointercancel',clear); el.addEventListener('pointerleave',clear);
  });
}
function gridHTML(items, opts={}){
  if(!items.length)return `<div class="empty">${t('暂无数据')}</div>`;
  return `<div class="grid">${items.map((c,i)=>cardHTML(c,{rank:opts.ranked?i+1:0})).join('')}</div>`;
}

/* ---------- 导航 ---------- */
function goto(page, opts={}){
  state.prevPage=state.page;
  state.page=page;
  $$('.page').forEach(p=>p.classList.toggle('on',p.id==='page-'+page));
  $$('[data-nav]').forEach(b=>b.classList.toggle('on',b.dataset.nav===page));
  const titleMap={home:'主页',board:'查看全部',discover:'发现',search:'搜索',library:'库',settings:'设置'};
  $('#top-title').textContent=t(titleMap[page]||'主页');
  $('#main').scrollTop=0;
  if(page==='home')renderHome();
  if(page==='board')renderBoard(opts.boardKey||state.boardTab);
  if(page==='discover')renderDiscover();
  if(page==='library')renderLibrary();
  if(page==='search')setTimeout(()=>{const el=state.mode==='mobile'?$('#q-top'):$('#q-page');el&&el.focus();},40);
}
function navBindings(){
  $$('[data-nav]').forEach(b=>b.addEventListener('click',()=>goto(b.dataset.nav)));
}

/* ---------- 首页 ---------- */
// 榜单缺省值随界面语言切换：日语→Filmarks，英语→全球口碑，其余→实时热门/国内口碑
function resetChartPicks(){
  const code=state.lang.code;
  state.chartPick={
    chart_movie:'hot_movie',
    chart_tv: code==='en' ? 'rank_tv_global' : code==='ja' ? 'rank_tv_filmarks' : 'hot_tv',
    chart_variety: code==='zh' ? 'rank_variety_cn' : 'rank_variety_world'
  };
  state.boardCache={};
}
function boardTab(key){ return BOARD_TABS.find(x=>x.key===(key||state.boardTab))||BOARD_TABS[0]; }
function activeChartKey(){ const tb=boardTab(); return tb.kind==='chart'?state.chartPick[tb.key]:''; }
function resolveBoard(key){
  const tb=BOARD_TABS.find(x=>x.key===key);
  if(tb)return {key:tb.key,kind:tb.kind,group:tb.group,
    chartKey:tb.kind==='chart'?state.chartPick[tb.key]:'',titleKey:tb.titleKey};
  const b=BOARDS.find(x=>x.key===key);
  if(b)return {key:b.key,kind:b.kind,group:b.group,
    chartKey:b.kind==='chart'?(state.chartPick[key]||key):'',titleKey:b.titleKey};
  if(state.chartIndex&&state.chartIndex[key])return {key,kind:'chart',chartKey:key,titleKey:state.chartIndex[key].title||key};
  return {key:'hot_movie',kind:'hot',group:'movie_hot',chartKey:'',titleKey:'热播电影'};
}
function boardByKey(key){ return resolveBoard(key); }
// 把旧板 key / 具体榜单 key 归一到六个标签页之一（竖版「查看全部」仍传旧 key）
function setBoardFocus(key){
  if(!key)return;
  if(BOARD_TABS.some(x=>x.key===key)){state.boardTab=key;return;}
  if(key==='taste')return;
  const hotTab=BOARD_TABS.find(x=>x.kind==='hot'&&x.group===key);
  if(hotTab){state.boardTab=hotTab.key;return;}
  const picked=Object.keys(CHART_PICKS).find(tk=>CHART_PICKS[tk].some(([k])=>k===key));
  if(picked){state.boardTab=picked;state.chartPick[picked]=key;return;}
  if(key.startsWith('rank_variety')){state.boardTab='chart_variety';state.chartPick.chart_variety=key;}
  else if(key.startsWith('rank_tv')){state.boardTab='chart_tv';state.chartPick.chart_tv=key;}
  else {state.boardTab='chart_movie';state.chartPick.chart_movie=key;}
}
async function loadChartIndex(){
  if(state.chartIndex)return state.chartIndex;
  try{const d=await api('/v1/charts');state.chartIndex=d.charts||{};}catch(e){state.chartIndex={};}
  return state.chartIndex;
}
async function loadBoard(key){
  const b=resolveBoard(key), f=state.boardFilter;
  const ckey=b.kind==='chart'?b.chartKey:'';
  const cacheKey=key+'|'+(b.kind==='hot'?f.region:'')+'|'+(b.kind==='hot'?f.sort:'')+'|'+ckey;
  if(state.boardCache[cacheKey])return state.boardCache[cacheKey];
  let items=[];
  try{
    if(b.kind==='taste'){
      const d=await api('/v1/home/grid?user_id=guest&limit=12');
      items=(d.items||[]).map(normCard).filter(c=>markState(c)?.rating!=='dislike');
    } else if(b.kind==='hot'){
      const d=await api('/v1/hot?group='+encodeURIComponent(b.group)
        +'&region='+encodeURIComponent(f.region)+'&sort='+encodeURIComponent(f.sort));
      items=(d.items||[]).map(normCard);
    } else {
      // 榜单按后端 curated 顺序展示，不再套用热播的排序参数
      const d=await api('/v1/charts?key='+encodeURIComponent(ckey));
      items=(d.items||[]).map(normCard);
      state.chartMeta[ckey]={title:d.title,count:d.count,note:d.note,total:items.length};
    }
  }catch(e){ items=[]; }
  state.boardCache[cacheKey]=items;
  return items;
}
const BOARD_REGIONS=[['all','全部'],['zh','华语'],['west','欧美'],['ko','韩国'],['ja','日本']];
const BOARD_SORTS=[['hot','热度'],['rating','评分'],['year','新旧']];
function boardTabsHTML(){
  return `<div class="board-selector" id="board-selector">${BOARD_TABS.map(x=>
    `<button class="board-chip focusable ${x.key===state.boardTab?'on':''}" data-board-tab="${x.key}">${t(x.titleKey)}</button>`).join('')}</div>`;
}
function boardFilterHTML(){
  const tb=boardTab();
  if(tb.kind==='chart'){
    const picks=CHART_PICKS[tb.key]||[];
    return '<div class="board-filter"><div class="bf-row"><span class="bf-label">'+t('榜单')+'</span><div class="bf-chips">'
      +picks.map(([k,l])=>`<button class="bf-chip focusable ${state.chartPick[tb.key]===k?'on':''}" data-pick="${esc(k)}">${t(l)}</button>`).join('')
      +'</div></div></div>';
  }
  const f=state.boardFilter;
  return '<div class="board-filter">'
    +'<div class="bf-row"><span class="bf-label">'+t('地区')+'</span><div class="bf-chips">'
    +BOARD_REGIONS.map(([v,l])=>`<button class="bf-chip focusable ${f.region===v?'on':''}" data-bf="region" data-bfv="${v}">${t(l)}</button>`).join('')
    +'</div></div>'
    +'<div class="bf-row"><span class="bf-label">'+t('排序')+'</span><div class="bf-chips">'
    +BOARD_SORTS.map(([v,l])=>`<button class="bf-chip focusable ${f.sort===v?'on':''}" data-bf="sort" data-bfv="${v}">${t(l)}</button>`).join('')
    +'</div></div></div>';
}
function bindBoardArea(root,rerender){
  $$('[data-board-tab]',root).forEach(b=>b.onclick=()=>{
    state.boardTab=b.dataset.boardTab; state.boardCache={}; rerender();
  });
  $$('[data-bf]',root).forEach(b=>b.onclick=()=>{
    state.boardFilter[b.dataset.bf]=b.dataset.bfv;
    state.boardCache={}; rerender();
  });
  $$('[data-pick]',root).forEach(b=>b.onclick=()=>{
    state.chartPick[state.boardTab]=b.dataset.pick;
    state.boardCache={}; rerender();
  });
}
function recNoteHTML(){
  return `<div class="rec-note"><span>${esc(at('推荐说明'))}</span><button class="link-btn focusable" id="rec-note-cta">${esc(at(isAuthed()?'继续标记':'立即注册'))} ›</button></div>`;
}
function bindRecNote(root){
  const btn=$('#rec-note-cta',root); if(!btn)return;
  btn.onclick=()=>{
    if(!isAuthed()){openAuthModal();return;}
    const first=root.querySelector('#taste-rail .card,[data-rail="taste"] .card');
    if(first){first.scrollIntoView({block:'center',inline:'center'});first.focus();}
  };
}
async function renderHome(){
  const root=$('#page-home');
  root.innerHTML=`<div class="page-head"><h1 data-i18n="主页">${t('主页')}</h1><div class="sub">${t('猜你口味')} · Stremio 风格发现</div></div><div class="skeleton"></div>`;
  if(state.mode==='tv'){
    const tb=boardTab(), ck=activeChartKey();
    root.innerHTML=`<div class="page-head"><h1>${t('主页')}</h1><div class="sub">${t('方向键移动焦点 · OK确认 · ≡快捷菜单')}</div></div>
      <div class="section"><div class="section-head"><h2>${t('猜你口味')}</h2><div class="spacer"></div><button class="link-btn focusable" data-board="taste">${t('换一批')} ›</button></div><div id="taste-rail" class="rail"><div class="rail-track"></div></div></div>
      ${recNoteHTML()}
      ${boardTabsHTML()}
      <div id="board-filter-slot">${boardFilterHTML()}</div>
      <div class="section-head"><h2 id="board-title">${t(tb.titleKey)}</h2><div class="spacer"></div><button class="link-btn focusable" id="board-more">${t('查看全部')} ›</button></div>
      ${tb.kind==='chart'?`<div class="chart-note" id="board-note">${esc(state.chartMeta[ck]?.note||'')}</div>`:''}
      <div id="board-grid"><div class="skeleton"></div></div>`;
    $$('[data-board="taste"]',root).forEach(b=>b.onclick=()=>{state.boardCache={};renderHome();});
    bindBoardArea(root,renderHome);
    bindRecNote(root);
    $('#board-more').onclick=()=>goto('board',{boardKey:state.boardTab});
    const [taste,board]=await Promise.all([loadBoard('taste'),loadBoard(state.boardTab)]);
    const tr=$('#taste-rail .rail-track'); if(tr){tr.innerHTML=taste.slice(0,12).map(c=>cardHTML(c)).join('');bindCards(tr);}
    const bg=$('#board-grid'); if(bg){bg.innerHTML=gridHTML(board.slice(0,49));bindCards(bg);}
    if(tb.kind==='chart'){const n=$('#board-note');if(n)n.textContent=state.chartMeta[ck]?.note||'';}
  } else {
    root.innerHTML=`<div class="page-head"><h1>${t('主页')}</h1><div class="sub">${t('猜你口味')} · ${t('热播电影')}</div></div>${recNoteHTML()}<div id="mobile-rows">${MOBILE_ROWS.map(k=>`<section class="rail" data-rail="${k}"><div class="section-head"><h2>${t(boardByKey(k).titleKey)}</h2><div class="spacer"></div><button class="link-btn focusable" data-more="${k}">${t('查看全部')}</button></div><div class="rail-track"><div class="skeleton" style="width:150px;height:225px;flex:0 0 150px"></div></div></section>`).join('')}</div>`;
    $$('[data-more]',root).forEach(b=>b.onclick=()=>goto('board',{boardKey:b.dataset.more}));
    bindRecNote(root);
    await Promise.all(MOBILE_ROWS.map(async k=>{
      const items=await loadBoard(k);
      const track=$(`[data-rail="${k}"] .rail-track`);
      if(track){track.innerHTML=items.slice(0,24).map(c=>cardHTML(c,{rank:k.startsWith('rank')||k.includes('top')?0:0})).join('');bindCards(track);}
    }));
  }
}
async function renderBoard(key){
  setBoardFocus(key);
  const tb=boardTab(), ck=activeChartKey(), isChart=tb.kind==='chart';
  const root=$('#page-board');
  root.innerHTML=`<div class="page-head"><h1>${esc(t(tb.titleKey))}</h1><div class="sub" id="board-count"></div></div>
    ${boardTabsHTML()}
    <div id="board-filter-slot">${boardFilterHTML()}</div>
    ${isChart?`<div class="chart-note" id="chart-note">${esc(state.chartMeta[ck]?.note||'')}</div>`:''}
    <div id="board-grid"><div class="skeleton"></div></div>`;
  bindBoardArea(root,()=>renderBoard(state.boardTab));
  const items=await loadBoard(state.boardTab);
  const cnt=$('#board-count'); if(cnt)cnt.textContent=t('共')+' '+items.length+' '+t('部');
  if(isChart){const n=$('#chart-note');if(n)n.textContent=state.chartMeta[ck]?.note||'';}
  const bg=$('#board-grid');
  if(bg){bg.innerHTML=gridHTML(items,{ranked:isChart});bindCards(bg);}
}

/* ---------- 发现 ---------- */
function filterGroups(){
  const rawOpts=(state.genreOptions[state.filters.type]||state.genreOptions.movie||[]);
  // 题材值统一为 {id,name} 对象：渲染高亮比较与点击存储必须同结构，否则取反后高亮永远失效。
  const genreOpts=rawOpts.map(o=>{
    const id=Array.isArray(o)?o[0]:(o.id??o.name);
    const name=Array.isArray(o)?o[1]:(o.name??String(o.id??o));
    return [{id, name}, name];
  });
  // 紧凑筛选：类型 / 年代(双滑块) / 语言矩阵(14) / 题材。地区维度已取消，用语言事实绕开分类敏感。
  // 年代与排序在面板内紧凑控件处理；精细维度继续后台打标，不暴露给用户。
  return [
    {key:'type',title:t('类型'),multi:false,opts:[['all',t('全部')],['movie',t('电影')],['series',t('电视剧')],['variety',t('综艺')]]},
    {key:'langTags',title:t('语言/字幕'),multi:true,matrix:true,opts:LANG_MATRIX.flatMap(g=>g.items.map(([label,code])=>[code,t(label)]))},
    {key:'genres',title:t('题材'),multi:true,opts:genreOpts}
  ];
}
function filterEquals(a,b){ return JSON.stringify(a)===JSON.stringify(b); }
function deepClone(v){ return JSON.parse(JSON.stringify(v)); }
// 单选维度（type/sort）存的是代码值，chips 必须从 filterGroups 的 opts 反查翻译文案，
// 不能把 movie/rating 这类代码直接显示给用户（中英混杂＝半成品观感）。
function chipValueLabel(k,v){
  // 排序已移出弹窗、不在 filterGroups 内，单独映射，避免显示 rating/hot 代码值。
  if(k==='sort')return t({rating:'评分',hot:'热度',year:'新旧'}[v]||v);
  const g=filterGroups().find(x=>x.key===k);
  if(g&&g.opts){
    const hit=g.opts.find(([ov])=>filterEquals(ov,v));
    if(hit)return t(hit[1]);
  }
  if(Array.isArray(v))return v.join('/');
  return t(String(v));
}
// chips 显示"当前编辑值"：面板打开时显示 draft（待提交），否则显示已生效的 filters。
function activeChipsHTML(){
  const f=state.filterDraft||state.filters, out=[];
  const labels={type:'类型',sort:'排序',genres:'题材',yearRange:'年代',yearBands:'年代',langTags:'语言',rating:'评分',quality:'画质',watched:'观看状态'};
  Object.keys(f).forEach(k=>{
    const v=f[k], def=defaultFilters()[k];
    if(filterEquals(v,def))return;
    let txt=t(labels[k]||k)+':';
    if(Array.isArray(v)){
      if(k==='yearBands')txt+=v.map(b=>b[0]===b[1]?b[0]:b[0]+'s').join('/');
      else if(k==='yearRange')txt+=v[0]+'–'+v[1];
      else txt+=v.map(x=>{
        if(k==='genres')return t(typeof x==='object'?(x.name||x.id):x);
        return chipValueLabel(k,x);
      }).join('/');
    }else txt+=chipValueLabel(k,v);
    out.push(`<button class="chip on focusable" data-clear="${k}">${esc(txt)} ×</button>`);
  });
  return out.join('');
}
function refreshChips(){
  const el=$('#active-chips'); if(el){el.innerHTML=activeChipsHTML();bindActiveChips();}
}
function bindActiveChips(){
  $$('#page-discover [data-clear]').forEach(b=>b.onclick=()=>{
    // chips 上的 × 属于结果区操作，即时生效：直接改已生效值并重算；面板若打开则同步 draft。
    const k=b.dataset.clear, def=defaultFilters()[k];
    state.filters[k]=def;
    if(state.filterDraft)state.filterDraft[k]=def;
    renderFilterPanel();
    refreshChips();
    applyFilters();
  });
}
function renderDiscover(){
  const root=$('#page-discover');
  const sortOpts=[['rating','评分'],['hot','热度'],['year','新旧']];
  root.innerHTML=`<div class="page-head"><h1>${t('发现')}</h1><div class="sub">${t('题材交集 · 地区/语言/年代合集 · 筛选不放宽')}</div></div>
    <div class="filter-bar" id="filter-bar">
      <button class="chip focusable" id="open-filter">${t('筛选')}</button>
      <div id="active-chips" class="chips"></div>
      <div class="sort-live" id="sort-live"><span class="lbl">${t('排序')}</span>${sortOpts.map(([v,l])=>`<button class="focusable ${state.filters.sort===v?'on':''}" data-sort="${v}">${t(l)}</button>`).join('')}</div>
      <div class="count" id="discover-count"></div>
    </div>
    <div id="discover-extra"></div><div id="discover-grid"><div class="skeleton"></div></div><div style="text-align:center;margin-top:18px"><button class="btn hidden" id="more-results">${t('加载更多')}</button></div>`;
  $('#open-filter').onclick=()=>{
    // 呼出：把已生效值复制到 draft，弹窗呈现三层布局；关闭（含点空白）＝提交。
    state.filterDraft=deepClone(state.filters);
    state.filterOpen=true;
    $('#filter-overlay').classList.add('on');
    renderFilterPanel();
    refreshChips();
    queuePreviewCount();
  };
  $$('#sort-live [data-sort]').forEach(b=>b.onclick=()=>{
    // 排序常驻：即时生效，边看海报边换；不进弹窗 draft。
    state.filters.sort=b.dataset.sort;
    state.filterPage=0;
    $$('#sort-live [data-sort]').forEach(x=>x.classList.toggle('on',x===b));
    refreshChips(); applyFilters();
  });
  bindActiveChips();
  renderFilterPanel();
  $('#active-chips').innerHTML=activeChipsHTML();
  const anyActive=Object.keys(state.filters).some(k=>!filterEquals(state.filters[k],defaultFilters()[k]));
  if(!anyActive){
    $('#discover-extra').innerHTML=`<div class="section"><div class="section-head"><h2>${t('猜你口味')}</h2></div><div class="rail"><div class="rail-track" id="disc-taste"></div></div></div>`;
    loadBoard('taste').then(items=>{const el=$('#disc-taste');if(el){el.innerHTML=items.slice(0,12).map(c=>cardHTML(c)).join('');bindCards(el);}});
  }
  applyFilters();
}
// 实时计数：面板内每次改动只发一个轻量 count 请求（debounce），只改底部数字，
// 列表不重排、面板不消失、焦点不丢；带序号防止旧结果覆盖新数字。
function queuePreviewCount(){
  clearTimeout(state.previewTimer);
  const seq=++state.previewSeq;
  state.previewTimer=setTimeout(async()=>{
    try{
      const body=buildFilterBody(0,state.filterDraft||state.filters);
      body.limit=1; body.offset=0;
      const d=await post('/v1/filter/count',body);
      if(seq!==state.previewSeq)return;
      const el=$('#fd-count'); if(el)el.textContent=d.total??'—';
    }catch(e){
      if(seq===state.previewSeq){const el=$('#fd-count');if(el)el.textContent='—';}
    }
  },160);
}
function commitFilter(){
  const overlay=$('#filter-overlay');
  if(!overlay.classList.contains('on'))return;
  state.filters=deepClone(state.filterDraft||state.filters);
  state.filterDraft=null; state.filterOpen=false;
  overlay.classList.remove('on');
  refreshChips();
  state.filterPage=0;
  applyFilters();
}
function renderFilterPanel(){
  const panel=$('#filter-panel'); if(!panel)return;
  const groups=filterGroups();
  const gOf=k=>groups.find(g=>g.key===k);
  const draft=state.filterDraft||state.filters;
  const YMIN=1930, YMAX=2026;
  const yr=(draft.yearRange&&draft.yearRange.length===2)?draft.yearRange:[YMIN,YMAX];
  // 题材交集提示：把当前选中的题材名串起来，明确告诉用户"必须同时满足"。
  const genreNames=(draft.genres||[]).map(x=>t(typeof x==='object'?(x.name||x.id):x));
  panel.innerHTML=`<div class="fd-head">
      <h2>${t('筛选')}</h2>
      <button class="clear focusable" id="clear-filters">${t('清空全部')}</button>
      <button class="fd-close focusable" id="fd-close" aria-label="${t('关闭')}">×</button>
    </div>
    <div class="fd-body">
      <div class="fd-layer">
        <div class="fd-row">
          <div class="fd-type">
            <div class="fd-sub">${t('类型')}</div>
            <div class="fd-seg">${gOf('type').opts.map(([v,label])=>`<button class="focusable ${filterEquals(draft.type,v)?'on':''}" data-fk="type" data-fv="${esc(JSON.stringify(v))}">${esc(label)}</button>`).join('')}</div>
          </div>
          <div class="fd-year">
            <div class="fd-sub">${t('年代')}<small>${t('左更早 · 右现在')}</small></div>
            <div class="fd-range">
              <div class="fd-range-track">
                <input type="range" id="year-lo" class="focusable" min="${YMIN}" max="${YMAX}" step="1" value="${yr[0]}" aria-label="${t('起始年代')}">
              </div>
              <div class="fd-range-val" id="year-range-label">${yr[0]} — ${YMAX}</div>
            </div>
          </div>
        </div>
      </div>
      <div class="fd-layer">
        <div class="fd-langmatrix">
          <div class="fd-sub">${t(gOf('langTags').title)}<small>${t('可多选（并集）')}</small></div>
          ${LANG_MATRIX.map(g=>`<div class="fd-lg"><span class="fd-lg-name">${t(g.group)}</span><div class="fd-checks">${g.items.map(([label,code])=>{
            const on=(draft.langTags||[]).some(x=>filterEquals(x,code));
            return `<button class="fd-check focusable ${on?'on':''}" data-fk="langTags" data-fv="${esc(JSON.stringify(code))}"><span class="box">${on?'✓':''}</span>${esc(t(label))}</button>`;
          }).join('')}</div></div>`).join('')}
        </div>
      </div>
      <div class="fd-layer">
        <div class="fd-and ${genreNames.length?'':'none'}" id="fd-and">${genreNames.length?t('当前组合')+'：'+esc(genreNames.join(' + '))+'，'+t('必须同时满足'):t('题材为交集：选中多个必须同时满足')}</div>
        <div class="fd-genres">${gOf('genres').opts.map(([v,label])=>{
          const on=(draft.genres||[]).some(x=>filterEquals(x,v));
          return `<button class="fd-genre focusable ${on?'on':''}" data-fk="genres" data-fv="${esc(JSON.stringify(v))}">${esc(label)}</button>`;
        }).join('')}</div>
      </div>
    </div>
    <div class="fd-foot">
      <span class="fd-count">${t('共找到')} <b id="fd-count">—</b> ${t('部')}</span>
      <button class="btn primary fd-ok focusable" id="fd-apply">${t('查看结果')}</button>
    </div>`;
  // 面板内所有点击＝取反，只改 draft：就地高亮 + chips + 交集提示 + 轻量计数；面板不消失、列表不动。
  $$('[data-fk]',panel).forEach(b=>b.onclick=()=>{
    const k=b.dataset.fk; const v=JSON.parse(b.dataset.fv); const g=gOf(k);
    const d=state.filterDraft||state.filters;
    if(g.multi){
      const arr=d[k], idx=arr.findIndex(x=>filterEquals(x,v));
      if(idx>=0)arr.splice(idx,1); else arr.push(v);
      const on=arr.some(x=>filterEquals(x,v));
      b.classList.toggle('on',on);
      const box=b.querySelector('.box'); if(box)box.textContent=on?'✓':'';
    }else{
      d[k]=v;
      $$(`[data-fk="${k}"]`,panel).forEach(x=>x.classList.remove('on'));
      b.classList.add('on');
    }
    updateAndHint();
    refreshChips();
    queuePreviewCount();
  });
  // 年代单滑块：下限＝所选起始年（早期），上限固定今年；拖到最左＝不限。
  const lo=$('#year-lo');
  const syncYear=()=>{
    const a=Number(lo.value);
    const d=state.filterDraft||state.filters;
    d.yearRange=(a===YMIN)?[]:[a,YMAX];
    const lab=$('#year-range-label'); if(lab)lab.textContent=a+' — '+YMAX;
    refreshChips(); queuePreviewCount();
  };
  lo.oninput=syncYear;
  function updateAndHint(){
    const d=state.filterDraft||state.filters;
    const names=(d.genres||[]).map(x=>t(typeof x==='object'?(x.name||x.id):x));
    const hint=$('#fd-and'); if(!hint)return;
    hint.classList.toggle('none',!names.length);
    hint.textContent=names.length?t('当前组合')+'：'+names.join(' + ')+'，'+t('必须同时满足'):t('题材为交集：选中多个必须同时满足');
  }
  $('#clear-filters').onclick=()=>{
    Object.assign(state.filterDraft||state.filters,defaultFilters());
    renderFilterPanel(); refreshChips(); queuePreviewCount();
  };
  // 关闭与查看结果等价：都提交 draft 并重算一次（呼出-操作-自动消失）。
  $('#fd-close').onclick=commitFilter;
  $('#fd-apply').onclick=commitFilter;
}
function localMatch(c){
  const f=state.filters;
  // 语言、题材、地区、年代均已在后端统一运算，前端不再二次过滤，
  // 否则电影卡片无 languages 字段会被误杀，且分页/计数会不一致。
  if(f.quality.length){
    const vals=(c.quality||[]).map(x=>String(x));
    if(!f.quality.some(q=>vals.includes(q)))return false;
  }
  if(f.watched!=='all'){
    const m=markState(c);
    if(!m)return false;
    if(f.watched==='unmarked'&&(m.rating||m.watched))return false;
    if(f.watched==='watched'&&!m.watched)return false;
    if(['like','so-so','dislike'].includes(f.watched)&&m.rating!==f.watched)return false;
  }
  return true;
}
function buildFilterBody(offset=0, src){
  const f=src||state.filters, b={limit:60,offset,sort:'hot',score_min:f.rating,score_max:10,genre_mode:'and',country_mode:'or'};
  if(f.sort==='rating')b.sort='score'; else if(f.sort==='year')b.sort='year';
  if(f.type==='series'||f.type==='variety')b.channel=f.type;
  const opts=state.genreOptions[f.type]||state.genreOptions.movie||[];
  b.genres=f.genres.map(v=>{
    const vn=typeof v==='object'?(v.name||v.id):v, vid=typeof v==='object'?(v.id??v.name):v;
    const hit=opts.find(o=>o.name===vn||String(o.id)===String(vid));
    return f.type==='movie'?(hit?(hit.name||vn):vn):(hit?(hit.id??vid):vid);
  });
  b.yearBands=f.yearBands||[];
  // 年代双滑块：区间 [lo,hi] 下推；空表示不限。
  b.yearRange=(f.yearRange&&f.yearRange.length===2)?f.yearRange:[];
  // 语言矩阵 14 桶：桶代码直接下推 langTags，后端按 lang_tags 做 OR 匹配。地区维度已取消。
  b.langTags=(f.langTags||[]).slice();
  return b;
}
function anyHardFilter(){
  const f=state.filters;
  return f.genres.length||(f.yearRange&&f.yearRange.length)||f.yearBands.length||(f.langTags&&f.langTags.length)||f.quality.length||f.watched!=='all'||f.rating>6;
}
async function applyFilters(append=false){
  const grid=$('#discover-grid'); if(!grid)return;
  const count=$('#discover-count'); if(count)count.textContent=t('加载中…');
  // 竞态保护：连续取反会产生多个并发请求，只接受最后一次（最新筛选值）的结果。
  const seq=++state.filterSeq;
  try{
    const data=await post('/v1/filter/query',buildFilterBody(append?state.filterPage*60:0));
    if(seq!==state.filterSeq)return;
    let items=(data.items||[]).map(normCard).filter(localMatch);
    const relaxed=data.relaxed && anyHardFilter();
    if(relaxed)items=[];
    if(!append){
      grid.innerHTML=items.length?gridHTML(items):`<div class="empty"><div>${t('没有符合条件的结果')}</div>${relaxed?'<div style="margin-top:8px">'+t('服务端放宽的结果不会展示，请选择放宽建议。')+'</div>':''}</div>`;
      bindCards(grid);
      if(count)count.textContent=t('共')+' '+(data.total||items.length)+' '+t('部');
      const extra=$('#discover-extra');
      if(!items.length&&extra){
        const suggestions=[];
        if(state.filters.genres.length)suggestions.push('genres');
        if(state.filters.yearBands.length)suggestions.push('yearBands');
        if(state.filters.langTags.length)suggestions.push('langTags');
        extra.insertAdjacentHTML('beforeend',`<div class="chips" style="margin-top:14px"><span style="color:var(--dim);font-size:12px">${t('建议放宽这些条件')}：</span>${suggestions.map(k=>`<button class="chip focusable" data-relax="${k}">− ${t(k)}</button>`).join('')}</div>`);
        $$('[data-relax]',extra).forEach(b=>b.onclick=()=>{state.filters[b.dataset.relax]=defaultFilters()[b.dataset.relax];renderDiscover();});
      }
      state.filterPage=0;
      const more=$('#more-results');
      if(more)more.classList.toggle('hidden',!data.has_more||relaxed);
      if(more)more.onclick=()=>{state.filterPage++;applyFilters(true);};
    }else if(items.length){
      const wrap=document.createElement('div'); wrap.innerHTML=gridHTML(items);
      const g=wrap.querySelector('.grid'); if(g)grid.querySelector('.grid').insertAdjacentHTML('beforeend',g.innerHTML);
      bindCards(grid);
    }
  }catch(e){
    if(seq!==state.filterSeq)return;
    if(!append)grid.innerHTML=`<div class="empty">${t('暂无数据')}（${esc(e.message||'')}）</div>`;
    if(count)count.textContent='';
  }
}

/* ---------- 搜索 ---------- */
async function doSearch(q){
  q=(q||'').trim(); if(!q)return;
  state.searchQuery=q;
  const box=$('#search-result');
  box.innerHTML=`<div class="skeleton" style="height:180px"></div>`;
  try{
    const d=await api('/v1/search?scope=all&q='+encodeURIComponent(q)+'&limit=24');
    const works=[...(d.exact||[]),...(d.title||[])].map(normCard);
    const people=d.people||[];
    box.innerHTML=works.length||people.length ?
      `<div class="section"><div class="section-head"><h2>${t('作品')} <span style="color:var(--dim);font-size:13px">${works.length}</span></h2></div>${gridHTML(works)}</div>
       ${people.length?`<div class="section"><div class="section-head"><h2>${t('人物')}</h2></div><div class="people-row">${people.slice(0,10).map(p=>`<div class="person-card focusable" tabindex="0"><h4>${esc(p.name||p.title||'')}</h4><p>${esc(p.who||'')}</p></div>`).join('')}</div></div>`:''}` :
      `<div class="empty">${t('没有找到相关作品或人物')}</div>`;
    bindCards(box);
  }catch(e){ box.innerHTML=`<div class="empty">${t('暂无数据')}</div>`; }
}
async function showSuggestions(input,sugEl){
  const q=input.value.trim();
  if(!q){sugEl.classList.add('hidden');return;}
  try{
    const d=await api('/v1/search?scope=all&q='+encodeURIComponent(q)+'&limit=12');
    const works=[...(d.exact||[]),...(d.title||[])].map(normCard).filter(c=>markState(c)?.rating!=='dislike').slice(0,6);
    if(!works.length){sugEl.classList.add('hidden');return;}
    sugEl.innerHTML=`<div class="sug-title">${t('作品')}</div>`+works.map(c=>`<button data-sug-key="${esc(c._key)}">${esc(c.title)} <span style="color:var(--dim)">${c.year||''}</span></button>`).join('');
    sugEl.classList.remove('hidden');
    $$('[data-sug-key]',sugEl).forEach(b=>b.onclick=()=>{const c=state.cardCache[b.dataset.sugKey];sugEl.classList.add('hidden');if(c)openDetail(c);});
  }catch(e){sugEl.classList.add('hidden');}
}
function bindSearch(){
  [['#q-top','#sug-top'],['#q-page','#sug-page']].forEach(([a,b])=>{
    const input=$(a),sug=$(b);
    let timer;
    input.addEventListener('input',()=>{clearTimeout(timer);timer=setTimeout(()=>showSuggestions(input,sug),280);});
    input.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();sug.classList.add('hidden');if(state.page!=='search')goto('search');doSearch(input.value);}});
  });
  $('#q-top-go').onclick=()=>{if(state.page!=='search')goto('search');doSearch($('#q-top').value);};
  $('#q-page-go').onclick=()=>doSearch($('#q-page').value);
}

/* ---------- 库 ---------- */
function renderLibrary(){
  const root=$('#page-library');
  const entries=Object.entries(state.marks).filter(([,m])=>m&&m.card);
  const tabs=[['all',t('全部')],['watched',t('已观看')],['like',t('喜欢')],['dislike',t('不喜欢')]];
  const counts={
    all:entries.length,
    watched:entries.filter(([,m])=>m.watched).length,
    like:entries.filter(([,m])=>m.rating==='like').length,
    dislike:entries.filter(([,m])=>m.rating==='dislike').length
  };
  root.innerHTML=`<div class="page-head"><h1>${t('库')}</h1><div class="sub">${t('全部')}＝${t('有任意标记的作品')}</div></div>
    <div class="library-tabs">${tabs.map(([k,l])=>`<button class="focusable ${state.libTab===k||(!state.libTab&&k==='all')?'on':''}" data-libtab="${k}">${l} ${counts[k]}</button>`).join('')}</div>
    <div id="lib-grid"></div>`;
  $$('[data-libtab]',root).forEach(b=>b.onclick=()=>{state.libTab=b.dataset.libtab;renderLibrary();});
  const tab=state.libTab||'all';
  const items=entries.filter(([,m])=>{
    if(tab==='all')return true;
    if(tab==='watched')return !!m.watched;
    return m.rating===tab;
  }).map(([,m])=>normCard(m.card));
  const g=$('#lib-grid'); g.innerHTML=items.length?gridHTML(items):`<div class="empty">${t('暂无数据')}</div>`;bindCards(g);
}

/* ---------- 详情与标记 ---------- */
const MARK_ACTIONS=[
  {id:'like',label:'喜欢',hint:'→'},
  {id:'so-so',label:'一般般',hint:'↓'},
  {id:'dislike',label:'不喜欢',hint:'←'},
  {id:'watched',label:'已观看',hint:'↑'}
];
async function openDetail(card){
  const c=normCard(card);
  const m=markState(c)||{};
  const overlay=$('#detail-overlay'),scroll=$('#detail-scroll');
  const wasOpen=overlay.classList.contains('on');
  scroll.innerHTML=detailHTML(c,m);
  scroll.scrollTop=0; // 详情每次都从顶部打开，关闭按钮始终可见
  overlay.classList.add('on');
  bindDetailActions(c);
  enrichDetail(c);
  if(isAuthed()&&!wasOpen){
    const mid=backendWorkId(c);
    if(mid)post('/v1/user/event',{kind:'detail_view',work_id:mid,source:'detail',payload:{title:c.title}}).catch(()=>{});
  }
}
function detailHTML(c,m={}){
  const sc=scoreText(c), genres=(c.genres||[]).slice(0,6).map(g=>`<span>${esc(typeof g==='object'?(g.name||''):g)}</span>`).join('');
  const backdrop=c.backdrop?`url("${esc(c.backdrop)}")`:'var(--bg2)';
  const synopsis=c.synopsis||t('暂无简介');
  return `<div class="detail-hero" style="--hero:${backdrop}"></div>
    <div class="detail-body">
      <div class="detail-poster">${c.poster?`<img src="${esc(c.poster)}" alt="">`:''}</div>
      <div class="detail-info">
        <h2>${esc(c.title)}</h2>
        <div class="detail-meta">${c.year?`<span>${c.year}</span>`:''}${sc?`<span class="score">★ ${sc}</span>`:''}<span>${esc(c._type==='series'?t('电视剧'):c._type==='variety'?t('综艺'):t('电影'))}</span>${c.rating_source?`<span>${esc(c.rating_source)}</span>`:''}</div>
        <div class="detail-tags">${genres}</div>
        ${c.reason?`<div class="reason">${t('为什么推荐')}：${esc(c.reason)}</div>`:''}
        <div class="detail-crew" id="detail-crew">
          <div><span class="k">${t('发行时间')}</span><span class="v" id="crew-release">${esc(c.release_date||(c.year?String(c.year):t('未标注')))}</span></div>
          <div><span class="k">${t('导演')}</span><span class="v" id="crew-directors">${(c.directors||[]).length?esc(c.directors.join(' / ')):t('未标注')}</span></div>
          <div><span class="k">${t('主演')}</span><span class="v" id="crew-cast">${(c.cast||[]).slice(0,8).length?esc(c.cast.slice(0,8).join(' / ')):t('未标注')}</span></div>
        </div>
        <div class="actions">
          ${MARK_ACTIONS.map(a=>`<button class="action-btn focusable ${a.id==='watched'?(m.watched?'on':''):(m.rating===a.id?'on':'')}" data-act="${a.id}">${esc(t(a.label==='已观看'?'已观看':a.label))}</button>`).join('')}
          <button class="action-btn play" disabled>${t('播放（规划中）')}</button>
        </div>
        <div style="font-weight:900;margin-bottom:6px">${t('简介')}</div>
        <div class="detail-synopsis">${esc(synopsis)}</div>
        <div class="detail-videos" id="detail-videos">
          <h3>${t('片花 / 影评')}</h3>
          <div class="video-grid" id="video-grid"></div>
          <div class="video-links" id="video-links"></div>
        </div>
      </div>
    </div>`;
}
function bindDetailActions(c){
  $('#detail-close').onclick=closeOverlays;
  $$('#detail-box [data-act]').forEach(b=>b.onclick=()=>{setMark(c,b.dataset.act);openDetail(state.cardCache[c._key]||c);});
}
function detailIsCurrent(c){const o=$('#detail-overlay');return o.classList.contains('on')&&!o.classList.contains('hidden')&&state.detailKey===c._key;}
async function enrichDetail(c){
  state.detailKey=c._key;
  let d=null;
  if(/^\d+$/.test(c._id)||/^-\d+$/.test(c._id)){
    try{d=await api('/v1/movies/'+c._id);}catch(e){}
  }else{
    try{const r=await api('/v1/works/master?q='+encodeURIComponent(c.title)+'&limit=1');d=(r.items||[])[0];}catch(e){}
  }
  if(!detailIsCurrent(c))return;
  const dcard=normCard(d); dcard._key=c._key; dcard.reason=c.reason;
  // 详情接口返回的演职员/发行日期补回卡片，供后续标记与复用。
  if(d){
    dcard.directors=d.directors||c.directors||[];
    dcard.cast=d.cast||c.cast||[];
    dcard.release_date=d.first_air_date||d.release_date||c.release_date||'';
    dcard.runtime=d.runtime||c.runtime||null;
  }
  state.cardCache[c._key]=dcard;
  if(d&&(d.synopsis||d.overview)){
    const s=$('#detail-box .detail-synopsis');
    if(s)s.textContent=d.synopsis||d.overview;
  }
  fillCrew(dcard);
  loadDetailVideos(c,dcard);
}
function fillCrew(c){
  if(!detailIsCurrent(c))return;
  const set=(id,val)=>{const el=$('#detail-box '+id);if(el)el.textContent=val||t('未标注');};
  set('#crew-release',c.release_date||(c.year?String(c.year):''));
  set('#crew-directors',(c.directors||[]).length?c.directors.join(' / '):'');
  set('#crew-cast',(c.cast||[]).slice(0,8).length?c.cast.slice(0,8).join(' / '):'');
}
function videoSearchLinks(c){
  const q=encodeURIComponent,title=c.original_title||c.title||'',cn=c.title||title;
  const links=[];
  if(state.lang.code==='zh')links.push({label:t('哔哩哔哩片花影评'),href:'https://search.bilibili.com/all?keyword='+q(cn+' 预告 影评')});
  else if(state.lang.code==='en')links.push({label:t('YouTube 片花影评'),href:'https://www.youtube.com/results?search_query='+q(title+' trailer review')});
  else if(state.lang.code==='ja')links.push({label:t('YouTube 片花影评'),href:'https://www.youtube.com/results?search_query='+q(title+' 予告 レビュー')});
  else links.push({label:t('YouTube 片花影评'),href:'https://www.youtube.com/results?search_query='+q(title+' 예고편 리뷰')});
  links.push({label:t('豆瓣影片页'),href:'https://search.douban.com/movie/subject_search?search_text='+q(cn)});
  return links;
}
async function loadDetailVideos(c,d){
  if(!detailIsCurrent(c))return;
  const grid=$('#detail-box #video-grid'), linksBox=$('#detail-box #video-links');
  const links=videoSearchLinks(d);
  if(linksBox)linksBox.innerHTML=links.map(x=>`<a href="${esc(x.href)}" target="_blank" rel="noopener noreferrer">${esc(x.label)} ↗</a>`).join('');
  let vids=[];
  const mid=backendWorkId(c);
  if(mid){
    try{
      const qs='?movie_id='+Math.abs(mid)+'&type='+encodeURIComponent(c._type)+'&lang='+encodeURIComponent(state.lang.code)+'&title='+encodeURIComponent(d.title||c.title)+'&orig='+encodeURIComponent(d.original_title||c.original_title||'');
      const r=await api('/v1/videos/embed'+qs);
      if(!detailIsCurrent(c))return;
      vids=(r&&r.videos)||[];
    }catch(e){}
  }
  if(!detailIsCurrent(c)||!grid)return;
  grid.innerHTML=vids.slice(0,4).map((v,i)=>{
    const thumb=v.thumb||'';
    return `<div class="vcard focusable" data-vi="${i}" ${thumb?`style="background-image:url('${esc(thumb)}')"`:''} title="${esc(v.title||t('片花 / 影评'))}"><div class="vplay">▶</div><div class="vcap">${esc(v.title||t('片花 / 影评'))}</div></div>`;
  }).join('')||`<div style="color:var(--dim);font-size:12px;grid-column:1/-1">${t('暂无可嵌入视频，可用下方链接搜索')}</div>`;
  $$('#detail-box .vcard').forEach(card=>{
    card.onclick=()=>{
      const v=vids[+card.dataset.vi]; if(!v||card.classList.contains('playing'))return;
      if(v.embed){
        card.classList.add('playing');
        card.innerHTML=`<iframe src="${esc(v.embed)}" allow="autoplay;encrypted-media;picture-in-picture" allowfullscreen></iframe>`;
      }else if(v.url){window.open(v.url,'_blank','noopener,noreferrer');}
    };
  });
}
function setMark(card,action){
  const c=normCard(card), key=c._key;
  const cur=state.marks[key]||{card:c};
  if(action==='watched')cur.watched=!cur.watched;
  else cur.rating=cur.rating===action?null:action;
  cur.updated_at=Date.now(); cur.card=c;
  if(!cur.watched&&!cur.rating)delete state.marks[key]; else state.marks[key]=cur;
  saveMarks();
  if(isAuthed())syncMarkRemote(c,state.marks[key]||{rating:null,watched:false});
  toast(t('已更新标记')+'：'+t(MARK_ACTIONS.find(a=>a.id===action)?.label||action));
  refreshAfterMark();
}
function refreshAfterMark(){
  state.boardCache={};
  if(state.page==='discover')renderDiscover();
  else if(state.page==='library')renderLibrary();
  else if(state.page==='home')renderHome();
  else if(state.page==='board')renderBoard();
}

/* ---------- 快捷菜单 ---------- */
function openCardMenu(c,anchor){
  const items=MARK_ACTIONS.map(a=>({id:a.id,label:t(a.label==='已观看'?'已观看':a.label),hint:a.hint,action:()=>setMark(c,a.id)}));
  openMenu(items,{title:c.title,anchor,grid:true,card:c});
}
function openMenu(items,opts={}){
  state.menu={open:true,items,center:state.mode==='tv',anchor:opts.anchor||null,card:opts.card||null};
  const box=$('#menu-box');
  const grid=opts.grid&&items.length<=4;
  box.innerHTML=`<h3>${esc(opts.title||t('快捷菜单'))}</h3>
    <div class="${grid?'menu-grid':'menu-list'}">${items.map((it,i)=>`<button class="mi focusable" data-mi="${i}"><span>${esc(it.label)}</span>${it.hint?`<span class="hint">${esc(it.hint)}</span>`:''}</button>`).join('')}</div>
    <div class="menu-foot">${state.mode==='tv'?'↑↓←→ 选择 · OK 确认 · Esc 返回':'点按选择 · 返回键关闭'}</div>`;
  $('#menu-overlay').classList.add('on');
  $$('[data-mi]',box).forEach(b=>b.onclick=()=>{const it=items[Number(b.dataset.mi)];closeMenu();it.action&&it.action();});
  if(items.length){
    // 四宫格打开即落焦到当前已选项（没有则第一项），DPAD / OK 可直接评价
    const cur=state.menu.card?markState(state.menu.card):null;
    let idx=0;
    if(cur&&cur.rating)idx=Math.max(0,items.findIndex(i=>i.id===cur.rating));
    box.querySelector('[data-mi="'+idx+'"]')?.focus();
  }
}
function closeMenu(){
  state.menu.open=false;
  $('#menu-overlay').classList.remove('on');
  const a=state.menu.anchor; if(a&&a.focus)a.focus();
}
function menuDirection(key){
  const map={ArrowUp:'↑',ArrowRight:'→',ArrowDown:'↓',ArrowLeft:'←'};
  const hint=map[key]; if(!hint)return false;
  const idx=state.menu.items.findIndex(i=>i.hint===hint);
  if(idx>=0){const b=$('#menu-box [data-mi="'+idx+'"]');if(b)b.focus();return true;}
  const list=$$('#menu-box [data-mi]'); if(list.length){const cur=list.indexOf(document.activeElement);let next=cur;if(key==='ArrowDown'||key==='ArrowRight')next=Math.min(list.length-1,cur+1);if(key==='ArrowUp'||key==='ArrowLeft')next=Math.max(0,cur<0?0:cur-1);list[next].focus();}
  return true;
}

/* ---------- 顶部弹窗 ---------- */
function openModal(html){ $('#modal-box').innerHTML=html; $('#modal-overlay').classList.add('on'); }
function closeOverlays(){
  if($('#menu-overlay').classList.contains('on'))return closeMenu();
  if($('#filter-overlay').classList.contains('on'))return commitFilter();
  $('#detail-overlay').classList.remove('on');
  state.detailKey=null;
  $('#modal-overlay').classList.remove('on');
  $('#lang-menu').classList.add('hidden');
  $$('.suggest').forEach(s=>s.classList.add('hidden'));
}
function openAuthModal(){
  let mode='login';
  const render=()=>{
    $('#auth-title').textContent=at(mode==='login'?'登录':'注册');
    $('#auth-pass2-wrap').classList.toggle('hidden',mode!=='register');
    $('#auth-email-wrap').classList.toggle('hidden',mode!=='register');
    $('#auth-submit').textContent=at(mode==='login'?'登录':'注册');
    $('#auth-pass').autocomplete=mode==='login'?'current-password':'new-password';
    $('#auth-error').textContent='';
  };
  openModal(`<div class="modal-tabs">
      <button class="on" data-auth-tab="login">${at('登录')}</button>
      <button data-auth-tab="register">${at('注册')}</button>
    </div>
    <h3 id="auth-title">${at('登录')}</h3>
    <form id="auth-form">
      <label class="modal-field"><span>${at('用户名')}</span><input id="auth-user" autocomplete="username" required></label>
      <label class="modal-field"><span>${at('密码')}</span><input id="auth-pass" type="password" required></label>
      <label class="modal-field hidden" id="auth-pass2-wrap"><span>${at('确认密码')}</span><input id="auth-pass2" type="password" autocomplete="new-password"></label>
      <label class="modal-field hidden" id="auth-email-wrap"><span>${at('邮箱（选填）')}</span><input id="auth-email" type="email"></label>
      <div class="modal-error" id="auth-error"></div>
      <button class="btn primary" id="auth-submit" type="submit">${at('登录')}</button>
    </form>
    <p class="auth-note">${at('原型账号：标记会保存到云端；登录后会把本机标记合并到账号。')}</p>`);
  $$('[data-auth-tab]').forEach(b=>b.onclick=()=>{
    mode=b.dataset.authTab;
    $$('[data-auth-tab]').forEach(x=>x.classList.toggle('on',x===b));
    render();
  });
  $('#auth-form').onsubmit=async e=>{
    e.preventDefault();
    const username=$('#auth-user').value.trim(), password=$('#auth-pass').value;
    const password2=$('#auth-pass2').value, email=$('#auth-email').value.trim();
    const err=$('#auth-error'), btn=$('#auth-submit');
    err.textContent='';
    if(!username||!password){err.textContent=at('请输入用户名和密码');return;}
    if(mode==='register'&&password!==password2){err.textContent=at('两次输入的密码不一致');return;}
    btn.disabled=true; btn.textContent=at('处理中…');
    try{
      const path=mode==='login'?'/v1/auth/login':'/v1/auth/register';
      const body=mode==='login'?{username,password}:{username,password,password2,email};
      const res=await post(path,body);
      if(!res||!res.token)throw new Error((res&&res.error)||at('操作失败'));
      const guest={...state.marks};
      try{localStorage.setItem('yj_marks_guest_v3',JSON.stringify(guest))}catch(_){}
      saveAuth(res.token,res,true);
      closeOverlays();
      toast(at(mode==='login'?'已登录，本机标记已合并到账号':'注册成功，本机标记已合并到账号'));
      await mergeGuestMarks(guest);
      await loadRemoteMarks();
      refreshAfterMark();
    }catch(ex){
      err.textContent=(ex&&ex.message)||at('操作失败');
      btn.disabled=false; btn.textContent=at(mode==='login'?'登录':'注册');
    }
  };
  render();
  $('#auth-user').focus();
}
function bindTopActions(){
  $('#lang-btn').onclick=e=>{e.stopPropagation();$('#lang-menu').classList.toggle('hidden');};
  $('#lang-menu').innerHTML=LANGS.map(l=>`<button data-code="${l.code}" class="${l.code===state.lang.code?'on':''}">${l.label}</button>`).join('');
  $$('#lang-menu button').forEach(b=>b.onclick=e=>{e.stopPropagation();$('#lang-menu').classList.add('hidden');setLang(b.dataset.code);});
  document.addEventListener('click',e=>{if(!e.target.closest('.lang-wrap'))$('#lang-menu').classList.add('hidden');});
  $('#login-btn').onclick=()=>{
    if(isAuthed()){
      openModal(`<h3>${at('账号')}</h3>
        <p>${at('已登录')}：<b>${esc(state.auth.user.username)}</b></p>
        <button class="btn primary" id="auth-logout">${at('退出登录')}</button>`);
      $('#auth-logout').onclick=async()=>{
        try{await post('/v1/auth/logout',{token:state.auth.token})}catch(e){}
        clearAuth();
        state.marks=loadMarks('yj_marks_guest_v3'); saveMarks();
        closeOverlays(); toast(at('已退出登录')); refreshAfterMark();
      };
      return;
    }
    openAuthModal();
  };
  $('#support-btn').onclick=()=>openModal(`<h3>${t('帮助与反馈')}</h3><p>${t('横版支持遥控器方向键、OK 与 ≡ 快捷菜单；竖版长按海报可直接标记。播放功能本版本不开放。')}</p><button class="btn primary" id="support-ok">${t('知道了')}</button>`);
  document.addEventListener('click',e=>{if(e.target.id==='support-ok')closeOverlays();});
  ['detail-overlay','menu-overlay','modal-overlay'].forEach(id=>{
    $('#'+id).addEventListener('click',e=>{if(e.target.id===id)closeOverlays();});
  });
  // 筛选弹窗：点弹窗外空白处＝提交并自动消失（呼出-操作-自动消失）。
  $('#filter-overlay').addEventListener('click',e=>{if(e.target.id==='filter-overlay')commitFilter();});
}

/* ---------- 键盘 / 鼠标 ---------- */
const FOCUS_SEL='button:not([disabled]),input,[tabindex="0"]';
function rectCenter(el){const r=el.getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2,w:r.width,h:r.height,r};}
function moveFocus(dir){
  const all=$$(FOCUS_SEL).filter(el=>el.offsetParent!==null&&!el.closest('.hidden'));
  const cur=document.activeElement&&all.includes(document.activeElement)?document.activeElement:state.lastFocus;
  if(!cur||!all.includes(cur)){all[0]?.focus();return;}
  const a=rectCenter(cur); let best=null,bestScore=Infinity;
  all.forEach(el=>{
    if(el===cur)return;
    const b=rectCenter(el), dx=b.x-a.x, dy=b.y-a.y;
    const ok=dir==='ArrowLeft'?dx<-3:dir==='ArrowRight'?dx>3:dir==='ArrowUp'?dy<-3:dy>3;
    if(!ok)return;
    const perp=dir==='ArrowLeft'||dir==='ArrowRight'?Math.abs(dy):Math.abs(dx);
    const main=dir==='ArrowLeft'||dir==='ArrowRight'?Math.abs(dx):Math.abs(dy);
    const score=main+perp*2.5;
    if(score<bestScore){bestScore=score;best=el;}
  });
  if(best){best.focus({preventScroll:true});best.scrollIntoView({block:state.fastScrolling?'center':'nearest',inline:'center'});state.lastFocus=best;}
}
function focusedCard(){
  const el=document.activeElement&&document.activeElement.closest?.('.card');
  return el?state.cardCache[el.dataset.cardKey]:null;
}
function bindInputModes(){
  const ARROWS=['ArrowUp','ArrowDown','ArrowLeft','ArrowRight'];
  const anyOverlay=()=>['detail-overlay','menu-overlay','modal-overlay','filter-overlay'].some(id=>$('#'+id).classList.contains('on'));

  /* 焦点态(Focus)：键盘/DPAD 产生，放大 + 光晕；稳定时间作为 ≡ 的前置条件 */
  function setFocusRing(el){
    $$('.card.focused').forEach(c=>{if(c!==el)c.classList.remove('focused');});
    if(el&&el.classList.contains('card')){
      el.classList.add('focused');
      state.focusSettledAt=Date.now();
      state.lastFocus=el;
    }
  }
  /* 焦点牵引：松手后吸附到主视口内最靠近中心的卡片（视觉回归） */
  function snapToCenter(){
    if(anyOverlay())return;
    const main=$('#main'); if(!main)return;
    const mr=main.getBoundingClientRect();
    if(mr.width<=0||mr.height<=0)return;
    const cx=mr.left+mr.width/2, cy=mr.top+mr.height/2;
    let best=null,bestD=Infinity;
    $$('.card').forEach(el=>{
      if(el.offsetParent===null)return;
      const r=el.getBoundingClientRect();
      if(r.bottom<mr.top||r.top>mr.bottom||r.right<mr.left||r.left>mr.right)return;
      const dx=r.left+r.width/2-cx, dy=r.top+r.height/2-cy;
      const d=dx*dx+dy*dy;
      if(d<bestD){bestD=d;best=el;}
    });
    if(!best)return;
    best.focus({preventScroll:true});
    setFocusRing(best);
  }
  function startHold(dir){
    if(state.holdTimer)return;
    state.fastScrolling=true;
    $$('.card.focused').forEach(c=>c.classList.remove('focused'));
    moveFocus(dir);
    state.holdTimer=setInterval(()=>moveFocus(dir),70); // 按住高速滑动，产生翻页感
  }
  function stopHold(){
    if(state.holdTimer){clearInterval(state.holdTimer);state.holdTimer=null;}
    if(state.fastScrolling){state.fastScrolling=false;snapToCenter();}
  }
  function clearOkHold(){ if(state.okHoldTimer){clearTimeout(state.okHoldTimer);state.okHoldTimer=null;} }
  /* ≡ 绝对前置条件：焦点在卡片上稳定停留 >= 0.5 秒，且卡片处于放大(Focus)态 */
  function canQuickMark(){
    const el=document.activeElement;
    if(!el||!el.classList.contains('card'))return false;
    if(state.fastScrolling||anyOverlay())return false;
    if(!el.classList.contains('focused'))return false;
    return Date.now()-(state.focusSettledAt||0)>=500;
  }
  function quickMark(){
    const c=focusedCard();
    if(c){
      if(canQuickMark())openCardMenu(c,document.activeElement);
      else toast(t('请先选中一部影片')); // 快速翻页中不弹菜单，避免盲扫误触
      return;
    }
    const f=document.activeElement;
    if(f&&f.dataset&&f.dataset.libtab){
      openMenu([['all','全部'],['watched','已观看'],['like','喜欢'],['dislike','不喜欢']].map(([id,label],i)=>({id,label,hint:['↑','→','←','↓'][i],action:()=>{state.libTab=id;renderLibrary();}})),{title:t('库')+' tabs',grid:true,anchor:f});
      return;
    }
    toast(t('请先选中一部影片'));
  }

  document.addEventListener('keydown',e=>{
    state.kbMode=true;
    if(e.key==='Escape'||e.key==='Backspace'){
      stopHold();clearOkHold();
      if(anyOverlay()){e.preventDefault();closeOverlays();}
      return;
    }
    if(state.menu.open){
      if(ARROWS.includes(e.key)){e.preventDefault();menuDirection(e.key);return;}
      if(e.key==='Enter'||e.key===' '){e.preventDefault();document.activeElement?.click();return;}
      return;
    }
    const typing=/INPUT|TEXTAREA/.test(document.activeElement?.tagName||'');
    if(e.key==='ContextMenu'||e.key==='Menu'||(!typing&&e.key.toLowerCase()==='m')){
      e.preventDefault(); quickMark(); return;
    }
    if(typing)return;
    if(ARROWS.includes(e.key)){e.preventDefault();startHold(e.key);return;}
    if(e.key==='Enter'&&document.activeElement?.classList?.contains('card')){
      e.preventDefault();
      if(!state.okHoldTimer&&!state.okLongPressed){
        state.okHoldTimer=setTimeout(()=>{
          state.okHoldTimer=null;
          const el=document.activeElement;
          const c=el&&el.classList.contains('card')?state.cardCache[el.dataset.cardKey]:null;
          if(c&&canQuickMark()){
            state.okLongPressed=true; state.suppressClick=true;
            openCardMenu(c,el); // 长按 OK 0.8 秒 = 交互降维
          }
        },800);
      }
    }
  });
  document.addEventListener('keyup',e=>{
    if(ARROWS.includes(e.key))stopHold();
    if(e.key==='Enter'){
      clearOkHold();
      if(state.okLongPressed){
        state.okLongPressed=false; state.suppressClick=true;
        setTimeout(()=>{state.suppressClick=false;},0);
      }else{
        const el=document.activeElement;
        if(el&&el.classList.contains('card'))el.click(); // 短按 OK = 打开详情
      }
    }
  });
  document.addEventListener('focusin',e=>{
    const el=e.target;
    if(!el.classList?.contains('card'))return;
    if(state.fastScrolling)return; // 快速滑动中不放大；松手吸附后由 setFocusRing 放大
    setFocusRing(el); // 键盘 Tab / D-pad 与鼠标聚焦都进入焦点态，悬停态另用细边框区分
  });
  window.addEventListener('blur',()=>{stopHold();clearOkHold();});
  document.addEventListener('pointerover',e=>{
    if(state.mode!=='tv')return;
    const el=e.target.closest?.(FOCUS_SEL); if(el&&el.offsetParent!==null){state.lastFocus=el;}
  });
  let hideTimer;
  document.addEventListener('mousemove',()=>{state.kbMode=false;document.body.classList.remove('pointer-hidden');clearTimeout(hideTimer);hideTimer=setTimeout(()=>document.body.classList.add('pointer-hidden'),3000);});
  document.addEventListener('wheel',e=>{
    const rail=e.target.closest?.('.rail-track');
    if(rail&&Math.abs(e.deltaY)>Math.abs(e.deltaX)){rail.scrollLeft+=e.deltaY;e.preventDefault();}
  },{passive:false});
  window.addEventListener('resize',()=>{applyMode();renderAll();});
}

/* ---------- 初始化 ---------- */
async function loadOptions(){
  try{
    const m=await api('/v1/meta/filter-options');
    state.genreOptions.movie=(m.genres||[]).map(x=>({name:x}));
  }catch(e){state.genreOptions.movie=['动作','剧情','喜剧','科幻','悬疑','爱情','犯罪','恐怖','纪录片'].map(x=>({name:x}));}
  for(const ch of ['series','variety']){
    try{const d=await api('/v1/works/options?channel='+ch);state.genreOptions[ch]=d.genres||[];}
    catch(e){state.genreOptions[ch]=[];}
  }
}
function renderAll(){
  $$('[data-i18n]').forEach(el=>{const k=el.dataset.i18n;if(el.tagName==='INPUT')el.placeholder=t(k);else el.textContent=t(k);});
  $('#lang-label').textContent=state.lang.label;
  updateAuthUI();
  renderHome();
  if(state.page==='discover')renderDiscover();
  if(state.page==='library')renderLibrary();
  if(state.page==='board')renderBoard();
}
async function init(){
  applyMode();
  const saved=localStorage.getItem('yj_ui_lang');
  state.lang=LANGS.find(l=>l.code===saved)||LANGS[0];
  document.documentElement.lang=state.lang.code;
  $('#lang-label').textContent=state.lang.label;
  navBindings();bindSearch();bindTopActions();bindInputModes();
  await loadOptions();
  await loadChartIndex();
  updateAuthUI();
  setLang(state.lang.code);
  goto('home');
  document.body.classList.add('ready');
  await restoreSession();
  refreshAfterMark();
}
init();
})();
