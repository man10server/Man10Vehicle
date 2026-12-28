/*
 * Man10Vehicle の車を作るための、Blockbench のプラグイン。
 *
 * テンプレート（chassis_template.bbmodel と car_template.bbmodel）から作った車を、次のように助ける。
 *
 *   - 画面に、1 ブロックごとの方眼、等身大のプレイヤー、自動で作られる左側を表示する。
 *   - 土台のホイールベースや全幅を、画面で見ながら調整する。
 *   - パネルに、車の大きさ（ブロック）、タイヤの接地、面の数を表示する。素材のボタンで、選んだ箱の素材を変える。
 *   - 「ハンドル」のグループの箱を、前輪と一緒に回るハンドルとして扱う。
 *   - 乗る人の姿勢（前傾、立ち乗りなど）を、座席の人形を画面で見ながら決める。
 *   - 車 1 台分のファイルを、リソースパックへ書き出す。サーバーに置く車種のファイルも作る。
 *
 * どこに何を書き出すかは、docs/車モデルの作り方.md のとおり。グループとテクスチャの名前には意味があり、
 * テンプレートを作る resourcepack/tools/template.py と揃えてある。
 */
(() => {
	'use strict';

	const ID = 'man10_vehicle';
	const CATEGORY = 'man10/vehicle';
	// 色の枠の番号。車種のファイルの colors は、この順に並べる。塗る面のない枠は書き出さず、後ろの番号を詰める。
	const SLOT = { body: 0, rim: 1, sub: 2 };
	const RIM_COLOR = 0xC0C0C0;

	// グループの名前の始まり。どれでもないものは、車体として扱う。
	const FRONT_WHEEL = '前輪', REAR_WHEEL = '後輪', SEATS = '座席', OPTIONS = 'オプション';
	// 形の違うホイールを入れるグループの名前。車体のグループ（「ホイールアーチ」など）と区別するため、この名前ちょうどのものだけを使う。
	const WHEEL_SHAPES = 'ホイール';
	// 名前にこれが入ったグループの中身は、左側にも写す。
	const MIRRORED = '左は自動';
	// 回るハンドルを入れるグループの名前の始まり。どのグループの中にあってもよい。
	const STEERING = 'ハンドル';
	// 座席の人形のうち、底の中心が座席の位置になる箱。
	const DUMMY_BODY = '体';
	// 姿勢を決めた人形の箱。腕と足は、ひじとひざで 2 つに分かれる（「先」が、手や足の先のほう）。どの箱も、X 軸で回して姿勢を付ける。
	// ふつうの人形では、両足が 1 つの箱「足」で、腕も 1 本ずつの箱になっている。
	const DOLL_HEAD = '頭';
	const DOLL_TRUNK = [DUMMY_BODY, '足 右', '足 右 先', '足 左', '足 左 先'], DOLL_ARMS = ['腕 右', '腕 右 先', '腕 左', '腕 左 先'];
	const DOLL_PARTS = [...DOLL_TRUNK, DOLL_HEAD, ...DOLL_ARMS];
	// スキンの 1 ピクセルの大きさ（元の大きさの人で、ブロック）。人の身長は 32 ピクセル。
	const SKIN_PIXEL = 0.9375 / 16;
	// 乗る姿勢の例。角度は度で、腕と足は、真下に下ろすと 0、まっすぐ前に上げると 90。ひじは前へ、ひざは後ろへ曲げる角度。
	// apart は、足の付け根の、体の中心からの距離（ピクセル）。
	const POSES = {
		sport: { name: '前傾（スポーツバイク）', lean: 44, arm: 58, elbow: 16, thigh: 60, knee: 92, apart: 4 },
		upright: { name: 'またがる（ふつうのバイク）', lean: 8, arm: 48, elbow: 18, thigh: 70, knee: 75, apart: 4 },
		stand: { name: '立ち乗り', lean: 45, arm: 45, elbow: 8, thigh: 25, knee: 48, apart: 4 },
		relaxed: { name: 'もたれる（車）', lean: -15, arm: 60, elbow: 20, thigh: 85, knee: 25, apart: 2 },
	};
	// ゲームが描く、ふつうに座った姿勢。姿勢を決めていない座席は、ここから始める。
	const SITTING = { lean: 0, arm: 36, elbow: 0, thigh: 81, knee: 0, apart: 2 };
	// 立ち乗りとみなす、ももの角度の上限（度）と、そのとき腰を座面からどれだけ上げるか（ピクセル）。
	const STANDING = 45, STAND_RISE = 5;
	// 腰の関節が、座面からどれだけ上にあるか（ピクセル）。ゲームの座った姿勢と同じ高さ。
	const HIP = 1.76;

	// 土台の床のグループと、前から順に並ぶ箱。タイヤの間の 2 つは、タイヤをよけて細くする。
	const CHASSIS = 'シャーシ';
	const FLOORS = ['床 前端', '床 前輪の間', '床 中央', '床 後輪の間', '床 後端'];
	// 床の厚み、タイヤのまわりの空き、全幅の端からタイヤまでの距離（モデルの単位）。
	const FLOOR_THICKNESS = 0.6, WHEEL_GAP = 0.4, WHEEL_INSET = 0.2;
	// 土台の寸法の例（ブロック）。
	const BASES = {
		kei: { name: '軽自動車', wheelbase: 2.3, width: 1.4, front: 0.5, rear: 0.4, floor: 0.15, diameter: 0.54, tyre: 0.18 },
		sedan: { name: 'セダン', wheelbase: 2.6, width: 1.85, front: 0.85, rear: 0.95, floor: 0.14, diameter: 0.6, tyre: 0.22 },
		sport: { name: 'スポーツカー', wheelbase: 2.5, width: 1.95, front: 0.9, rear: 0.8, floor: 0.1, diameter: 0.64, tyre: 0.26 },
		van: { name: 'バン', wheelbase: 2.6, width: 1.7, front: 0.75, rear: 1, floor: 0.17, diameter: 0.62, tyre: 0.2 },
		kei_truck: { name: '軽トラック', wheelbase: 1.9, width: 1.4, front: 0.6, rear: 0.7, floor: 0.25, diameter: 0.52, tyre: 0.16 },
	};

	// Man10 のリソースパックに共通で入っている、1 色のテクスチャ（textures/man10/common/<名前>.png）と、その色。
	// Man10 のリソースパックでは、1 色のテクスチャは車ごとに足さず、ここから選ぶ決まりになっている。
	const COMMON_COLORS = {
		white: [255, 255, 255], lightgray: [211, 211, 211], silver: [192, 192, 192], cornsilk: [255, 248, 220],
		gray12: [51, 51, 51], gray14: [17, 17, 17],
	};
	const COMMON = 'man10/common';

	// テクスチャの名前と、書き出すときの扱い。リムは「リム <id> <表示名>」という名前で、いくつでも足せる。
	// 1 色の素材は、同じ色の共通のテクスチャがあれば、それを指す。色を合わせる前の色（was）のままの素材は、common を指す。
	// 塗装は、ゲームで色を掛けるための白い絵にして書き出すので、1 色なら何色でも白を指す。
	const MATERIALS = {
		'塗装': { file: 'paint', slot: SLOT.body, common: 'white' },
		'サブ塗装': { file: 'paint2', slot: SLOT.sub, common: 'white' },
		'黒': { file: 'black', common: 'gray14', was: [22, 22, 24] },
		'濃い灰': { file: 'dark', common: 'gray12', was: [54, 56, 60] },
		'銀': { file: 'silver', common: 'silver', was: [186, 189, 195] },
		'シート': { file: 'seat' },
		'ガラス': { file: 'glass', glass: true },
		'ヘッドライト': { file: 'lamp_head', lamp: 'head', common: 'lightgray', was: [206, 211, 216] },
		'ブレーキランプ': { file: 'lamp_brake', lamp: 'brake' },
		'タイヤ': { file: 'tire', tyre: true, common: 'gray14', was: [24, 24, 24] },
		'人形': { file: 'dummy', dummy: true },
	};
	// 点灯したランプと、プラグインが立てるフラグの番号。色は、共通のテクスチャ（common）か、ここで決めた色（color）。
	const LAMPS = { brake: { flag: 0, color: [255, 45, 35] }, head: { flag: 1, common: 'cornsilk' } };
	const WHEELS_APART = 2;
	// プラグインは、窓を車体と別に表示する（ゲームが車体を先に描くので、窓越しの車体が消えない）。
	// 1 つ目が立っていると車体から窓を外し、2 つ目が立っていると窓だけを描く。
	const GLASS_APART = 3, GLASS_ONLY = 4;
	// ハンドルも、プラグインが車体と別に表示して、前輪と一緒に回す。フラグの意味は窓と同じ。
	const STEERING_APART = 5, STEERING_ONLY = 6;
	// 立っていると、タイヤ 1 本だけを描く。車体からタイヤを外すフラグは、上の WHEELS_APART。
	const WHEEL_ONLY = 7;
	// 立っていると、ハンドルのガラス（バイクの風防など）だけを描く。窓と同じ理由で、ハンドルとも別に表示する。
	const STEERING_GLASS_ONLY = 8;
	// 1 つ目が立っていると、座席の人形だけを描く。どの部分を描くかは、strings の最初で伝わる。2 つ目は、腕の細い人形。
	const DOLL_ONLY = 9, SLIM_ARMS = 10;
	// 塗装の絵の一番明るい色を決めるとき、小さな照り返しに引きずられないよう、明るいほうから数えて除く点の割合。
	const STRAY = 0.01;
	// バイクのハンドルとフォークが、前輪をいっぱいに切ったときに回る角度（度）。
	const FORK_TURN = 30;
	// バイクが、曲がるときに内側へ傾く角度の上限（度）。
	const BIKE_LEAN = 35;
	// 点灯したランプを、消えているランプよりどれだけ大きくするか。
	const LAMP_GROW = 0.1;
	// 色の違う面が、これより近くに重なっていると、離れて見たときにちらつく。
	const FLICKER = 0.1;
	// 車体のポリゴン（箱）の数の目安。車体・窓・ハンドル・付け替えパーツを数え、ホイールは数えない。
	const MAX_BOXES = 200;
	// 画面のスロット以外で表示するときの、車の長いほうの辺の大きさ（モデルの単位。16 で 1 ブロック）。
	// 順に、手に持った姿をほかの人から見たとき、自分の視点で見たとき、地面に落ちたとき、頭に載せたとき、額縁に入れたとき。
	const HELD_SIZE = 10, SEEN_SIZE = 20, DROPPED_SIZE = 10, WORN_SIZE = 10, FRAMED_SIZE = 31.2;

	const SIDES = ['north', 'east', 'south', 'west', 'up', 'down'];
	const MIRROR_SIDE = { north: 'north', south: 'south', up: 'up', down: 'down', east: 'west', west: 'east' };
	// 面の向き。[軸, 正の側か]。
	const NORMAL = { west: [0, false], east: [0, true], down: [1, false], up: [1, true], north: [2, false], south: [2, true] };

	const DEFAULTS = {
		id: '', name: '', number: 20, scale: 1.6, rider_scale: 0.75,
		// 走行性能は、車の諸元表と同じ見方で持つ: 最高速度（km/h）、0→100 km/h の秒数、最小回転半径（m）、100 km/h からの制動距離（m）。
		max_speed_kmh: 43.2, zero_to_100_seconds: 0.35, turning_radius: 8.6, braking_distance: 9.6, durability: 15, price: 3,
		exported_to: '',
	};

	const round = (value, digits = 4) => Number(value.toFixed(digits)) + 0;
	/** 以前の形（ブロック/tick の単位）で保存された走行性能を、いまの単位に直した設定。 */
	function modernized(settings) {
		const { max_speed: speed, acceleration, turn_rate: turn, ...rest } = settings;
		if (speed > 0) rest.max_speed_kmh = round(speed * 72, 1);
		if (acceleration > 0) rest.zero_to_100_seconds = round(100 / 72 / acceleration / 20, 2);
		if (speed > 0 && turn > 0) rest.turning_radius = round(speed / (turn * Math.PI / 180), 1);
		return rest;
	}
	const settingsOf = project => modernized(Object.assign({}, DEFAULTS, project && project[ID]));
	/** モデルの 1 単位が、ワールドで何ブロックになるか。 */
	const unitOf = settings => settings.scale / 16;
	const isCar = () => !!Project && Format.id === 'java_block' && (Project[ID]?.scale > 0 || Group.all.some(group => group.name === '車体'));

	// --- モデルを読む ---------------------------------------------------------------------------

	/**
	 * テクスチャの名前。Mac でファイルに保存した絵は、名前の濁点が別の文字に分かれて（NFD）戻ってくるので、
	 * 1 文字にまとめ直す。
	 */
	const nameOf = texture => texture.name.normalize('NFC').replace(/\.png$/i, '').trim();

	/** テクスチャの名前だけで決まる素材。 */
	function namedMaterial(texture) {
		const name = nameOf(texture);
		if (Object.hasOwn(MATERIALS, name)) return { name, texture, ...MATERIALS[name] };
		const rim = name.match(/^リム\s+([a-z0-9_]+)(?:\s+(.+))?$/);
		if (rim) return { name, texture, file: 'rim_' + rim[1], slot: SLOT.rim, rim: { id: rim[1], name: rim[2] || rim[1] } };
		// 作る人が足した絵。ファイル名に使えない名前なら、番号で付ける。
		return { name, texture, file: /^[a-z0-9_]+$/.test(name) ? name : 'texture_' + Texture.all.indexOf(texture) };
	}

	/** [texture] の素材。同じ名前の絵が何枚かあるときは、絵が混ざらないよう、2 枚目から番号を付けて別のファイルにする。 */
	function materialOf(texture) {
		const material = namedMaterial(texture);
		const nth = Texture.all.filter(each => namedMaterial(each).file === material.file).indexOf(texture);
		return nth > 0 ? { ...material, file: `${material.file}_${nth + 1}` } : material;
	}

	/** 塗装の素材。素材を付けていない面は、塗装として扱う。 */
	const paint = () => Texture.all.find(texture => materialOf(texture).slot === SLOT.body);

	/** Blockbench の箱 [cube] を、書き出し用の箱にする。 */
	function boxOf(cube, problems) {
		const inflate = cube.inflate || 0;
		const turned = [0, 1, 2].filter(axis => Math.abs(cube.rotation[axis]) > 1e-4);
		if (turned.length > 1) problems.errors.push(`「${cube.name}」が 2 つの向きに回っています。回転は 1 つの軸だけにしてください`);
		const faces = {};
		for (const side of SIDES) {
			const face = cube.faces[side];
			// texture が null の面は、作らない面。
			if (!face || face.texture === null) continue;
			const texture = face.getTexture() || paint();
			if (texture) faces[side] = { material: materialOf(texture), uv: face.uv.slice(), rotation: face.rotation || 0 };
		}
		return {
			name: cube.name,
			cube,
			from: cube.from.map((value, axis) => Math.min(value, cube.to[axis]) - inflate),
			to: cube.to.map((value, axis) => Math.max(value, cube.from[axis]) + inflate),
			rotation: turned.length ? { axis: turned[0], angle: cube.rotation[turned[0]], origin: cube.origin.slice() } : null,
			faces,
		};
	}

	/** [box] を、車の左右の中心（x = 8）で反対側に写したもの。 */
	function mirrored(box) {
		const faces = {};
		for (const side in box.faces) {
			const face = box.faces[side], [u0, v0, u1, v1] = face.uv;
			faces[MIRROR_SIDE[side]] = { ...face, uv: [u1, v0, u0, v1] };
		}
		return {
			name: box.name + ' 左',
			cube: box.cube,
			copy: true,
			from: [16 - box.to[0], box.from[1], box.from[2]],
			to: [16 - box.from[0], box.to[1], box.to[2]],
			rotation: box.rotation && {
				axis: box.rotation.axis,
				angle: box.rotation.axis === 0 ? box.rotation.angle : -box.rotation.angle,
				origin: [16 - box.rotation.origin[0], box.rotation.origin[1], box.rotation.origin[2]],
			},
			faces,
		};
	}

	const isMirrored = group => group.name.includes(MIRRORED);

	const isSteering = node => node instanceof Group && node.name.startsWith(STEERING);
	const steeringGroup = () => Group.all.find(group => isSteering(group) && group.export !== false);

	/**
	 * [node] の中の箱を、順に [visit](箱, 左側にも写すか) へ渡す。書き出さない設定の箱は飛ばす。
	 * 回るハンドルは、車体とは別のモデルにするので、ここでは渡さない。
	 */
	function eachCube(node, visit, mirror = false) {
		if (node.export === false || isSteering(node)) return;
		if (node instanceof Cube) visit(node, mirror);
		else if (node instanceof Group) for (const child of node.children) eachCube(child, visit, mirror || isMirrored(node));
	}

	/** [node] の中の箱を、左に写した分も含めて並べる。 */
	function boxesIn(node, problems) {
		const boxes = [];
		eachCube(node, (cube, mirror) => {
			const box = boxOf(cube, problems);
			boxes.push(box);
			if (mirror) boxes.push(mirrored(box));
		});
		return boxes;
	}

	// 面の向きと、その面に貼った絵の右と上が向く先（外から見て）。それぞれ [軸, 符号]。
	const FACE_AXES = {
		north: { normal: [2, -1], right: [0, -1], up: [1, 1] },
		south: { normal: [2, 1], right: [0, 1], up: [1, 1] },
		east: { normal: [0, 1], right: [2, -1], up: [1, 1] },
		west: { normal: [0, -1], right: [2, 1], up: [1, 1] },
		up: { normal: [1, 1], right: [0, 1], up: [2, -1] },
		down: { normal: [1, -1], right: [0, 1], up: [2, 1] },
	};

	/**
	 * ゲームが読める回転（±45° まで）に直した [box]。見た目は変わらない。
	 * それより大きく回した箱は、90° 単位で向きを変えた箱に置き換えて、残りの角度だけ回す。
	 */
	function settled(box) {
		if (!box.rotation || Math.abs(box.rotation.angle) <= 45 + 1e-4) return box;
		const { axis, origin } = box.rotation, [b, c] = [(axis + 1) % 3, (axis + 2) % 3];
		const quarters = Math.round(box.rotation.angle / 90), angle = box.rotation.angle - quarters * 90;
		// 向き [軸, 符号] を、軸のまわりに 90° 回した向き。
		const turn = ([along, sign]) => along === b ? [c, sign] : along === c ? [b, -sign] : [along, sign];
		const same = (one, other, sign = 1) => one[0] === other[0] && one[1] === other[1] * sign;
		let { from, to, faces } = box;
		for (let count = 0; count < (quarters % 4 + 4) % 4; count++) {
			const [low, high] = [from.slice(), to.slice()];
			low[b] = origin[b] - (to[c] - origin[c]);
			high[b] = origin[b] - (from[c] - origin[c]);
			low[c] = origin[c] + (from[b] - origin[b]);
			high[c] = origin[c] + (to[b] - origin[b]);
			const turned = {};
			for (const [side, face] of Object.entries(faces)) {
				const normal = turn(FACE_AXES[side].normal), up = turn(FACE_AXES[side].up);
				const [onto, axes] = Object.entries(FACE_AXES).find(([, each]) => same(each.normal, normal));
				// 面の rotation は、絵を時計回りに回す角度。
				const spin = same(up, axes.up) ? 0 : same(up, axes.right) ? 90 : same(up, axes.up, -1) ? 180 : 270;
				turned[onto] = { ...face, rotation: (face.rotation + spin) % 360 };
			}
			[from, to, faces] = [low, high, turned];
		}
		return { ...box, from, to, faces, rotation: Math.abs(angle) > 1e-4 ? { axis, angle, origin } : null };
	}

	const groupsNamed = start => Outliner.root.filter(node => node instanceof Group && node.export !== false && node.name.startsWith(start));

	function corners(box) {
		const points = [];
		for (let index = 0; index < 8; index++) {
			const point = [0, 1, 2].map(axis => (index >> axis & 1 ? box.to : box.from)[axis]);
			if (box.rotation) {
				const { axis, angle, origin } = box.rotation;
				const [a, b] = [(axis + 1) % 3, (axis + 2) % 3];
				const cos = Math.cos(angle * Math.PI / 180), sin = Math.sin(angle * Math.PI / 180);
				const [p, q] = [point[a] - origin[a], point[b] - origin[b]];
				point[a] = origin[a] + p * cos - q * sin;
				point[b] = origin[b] + p * sin + q * cos;
			}
			points.push(point);
		}
		return points;
	}

	/** [boxes] 全体の範囲。箱がなければ null。 */
	function boundsOf(boxes) {
		if (!boxes.length) return null;
		const points = boxes.flatMap(corners);
		const edge = pick => [0, 1, 2].map(axis => pick(...points.map(point => point[axis])));
		return { from: edge(Math.min), to: edge(Math.max) };
	}

	const usesMaterial = (box, test) => Object.values(box.faces).some(face => test(face.material));

	/** タイヤ 1 本のグループ [group] の、中心・半径・幅。大きさは「タイヤ」の素材の箱で測る。 */
	function measureWheel(group) {
		const boxes = [];
		eachCube(group, cube => boxes.push(boxOf(cube, { errors: [] })));
		const rubber = boxes.filter(box => usesMaterial(box, material => material.tyre));
		const bounds = boundsOf(rubber.length ? rubber : boxes);
		if (!bounds) return null;
		return {
			group,
			steers: group.name.startsWith(FRONT_WHEEL),
			centre: [0, 1, 2].map(axis => (bounds.from[axis] + bounds.to[axis]) / 2),
			radius: (bounds.to[1] - bounds.from[1]) / 2,
			width: bounds.to[0] - bounds.from[0],
			bottom: bounds.from[1],
			outside: boxes.length ? boundsOf(boxes) : bounds,
		};
	}

	/** タイヤ [wheel] が、二輪の車のように、車の真ん中に 1 本だけ付くものか。左右の中心の線をまたいでいれば、そうみなす。 */
	const isCentral = wheel => Math.abs(wheel.centre[0] - 8) < wheel.width / 2;

	const wheelsOf = () => [...groupsNamed(FRONT_WHEEL), ...groupsNamed(REAR_WHEEL)].map(measureWheel).filter(Boolean);

	const isWheelShapes = node => node instanceof Group && node.name.normalize('NFC').trim() === WHEEL_SHAPES;

	/**
	 * 座席の人形ごとの、座面の中心の位置。最初の 1 つが運転席。
	 * [doll] は、姿勢を決めた人形の、名前から箱を引く表。姿勢を決めていない、ふつうの人形なら null。
	 */
	function seatsOf() {
		const seats = [];
		for (const parent of groupsNamed(SEATS)) {
			for (const group of parent.children) {
				if (!(group instanceof Group) || group.export === false) continue;
				const cubes = group.children.filter(child => child instanceof Cube);
				const body = cubes.find(cube => cube.name.startsWith(DUMMY_BODY)) || cubes[0];
				if (!body) continue;
				const doll = cubes.some(cube => cube.name === '足 右') ? Object.fromEntries(DOLL_PARTS.map(name => [name, cubes.find(cube => cube.name === name)])) : null;
				let at = [(body.from[0] + body.to[0]) / 2, Math.min(body.from[1], body.to[1]), (body.from[2] + body.to[2]) / 2];
				if (doll) {
					// 姿勢を決めた人形では、体の箱の底が腰の関節で、座面より少し上にある。体の幅は 8 ピクセル。
					at = turned(at, boxOf(body, { errors: [] }).rotation);
					at[1] -= HIP * Math.abs(body.to[0] - body.from[0]) / 8;
				}
				seats.push({ name: group.name, group, cubes, doll, at });
			}
		}
		return seats;
	}

	/** 「ハンドル」のグループの箱。グループがなければ空。 */
	function steeringBoxes(problems) {
		const group = steeringGroup();
		return group ? cubesOf(group).filter(cube => cube.export !== false).map(cube => boxOf(cube, problems)) : [];
	}

	/**
	 * 回るハンドル。箱と、回る中心の位置、軸を X 軸のまわりに傾けた角度（度）。「ハンドル」のグループに箱がなければ null。
	 * 左右に写すグループの中にあっても、写さない。
	 *
	 * 前輪 [front] が真ん中に 1 本だけ付くバイクでは、前輪もフォークもハンドルと一緒に回る。前輪の中心とハンドルのグループの
	 * 中心を結ぶ線を軸にするので、箱の傾きは揃っていなくてよい。軸が前輪の中心を通るので、回しても前輪の位置は動かない。
	 *
	 * ほかの車では、グループの中心を通る、前後の向きの軸で回る。ハンドルを傾けるときは、すべての箱を、X 軸のまわりに同じ角度だけ回しておく。その角度が、ハンドルの傾きになる。
	 * X 軸のまわりに回した箱が 1 つもなければ、傾けていないハンドルで、前後の向きの軸で回る。このときは、箱をほかの軸で
	 * 回してあってもよい（丸いハンドルの、輪の斜めの部分など）。箱は 1 つの軸でしか回せないので、傾きと両方は付けられない。
	 */
	function steeringOf(front, problems) {
		const boxes = steeringBoxes(problems);
		if (!boxes.length) return null;
		const bounds = boundsOf(boxes), centre = [0, 1, 2].map(axis => (bounds.from[axis] + bounds.to[axis]) / 2);
		if (isCentral(front)) {
			const [, y, z] = front.centre;
			// 軸の向きは、右に切るときに右回りになるよう、ハンドルから前輪へ向かう向きで測る。
			return { boxes, tilt: Math.atan2(y - centre[1], centre[2] - z) * 180 / Math.PI, turn: FORK_TURN, centre: [8, y, z] };
		}
		const tilted = boxes.filter(box => box.rotation && box.rotation.axis === 0);
		const tilt = tilted.length ? tilted[0].rotation.angle : 0;
		const same = tilted.every(box => Math.abs(box.rotation.angle - tilt) < 1e-4);
		if (!same || (tilted.length && tilted.length < boxes.length)) {
			problems.errors.push(`「${STEERING}」のグループを傾けるときは、すべての箱を、X 軸のまわりに同じ角度で回してください。X 軸で回した箱と、そうでない箱が混ざっています（丸いハンドルのように、ほかの軸で回した箱を使うときは、どの箱も X 軸では回さないでください）`);
		}
		return { boxes, tilt, centre };
	}

	function bodyNodes() {
		const others = [FRONT_WHEEL, REAR_WHEEL, SEATS, OPTIONS];
		return Outliner.root.filter(node => !(node instanceof Group && others.some(start => node.name.startsWith(start))) && !isWheelShapes(node));
	}

	/** 「<id> <表示名>」という名前を分ける。id がなければ null。 */
	function choiceName(name) {
		const found = name.trim().match(/^([a-z0-9_]{1,32})(?:\s+(.+))?$/);
		return found && { id: found[1], name: found[2] || found[1] };
	}

	/** 車の大きさを測る箱。車体の箱 [body] と、前輪が真ん中に 1 本だけ付くバイクでは、車体の前に出るフォークを含むハンドルの箱。 */
	const outerBoxes = (body, wheels) => wheels.some(wheel => wheel.steers && isCentral(wheel)) ? [...body, ...steeringBoxes({ errors: [] })] : body;

	/** 車の大きさ。ミラーのように横へ張り出す部品は、ぶつかる範囲に入れない。 */
	function sizeOf(boxes) {
		const bounds = boundsOf(boxes.filter(box => !box.name.includes('ミラー')));
		if (!bounds) return null;
		return {
			width: 2 * Math.max(8 - bounds.from[0], bounds.to[0] - 8),
			length: bounds.to[2] - bounds.from[2],
			height: bounds.to[1],
			centre: (bounds.from[2] + bounds.to[2]) / 2,
		};
	}

	// --- 座席の人形 -----------------------------------------------------------------------------

	/**
	 * スキンを写す箱 [box] を、スキンの 1 ピクセルを 1 枚の面にした、モデルの箱にする。大きさは [width]×[height]×[depth] ピクセル。
	 *
	 * 絵を貼る代わりに、面ごとに番号（tintindex）を付けて、プラグインが 1 面ずつ色を塗る。番号は [first] から始めて、
	 * 上の段から順に、前・後ろ・右・左、最後に上と下の面。どの向きも、スキンの絵の左上から数える。
	 * この順番は、プラグインの Skin.kt と揃えてある。どちらかを変えるときは、もう一方も同じように変える。
	 */
	function skinned(box, [width, height, depth], first) {
		const step = [width, height, depth].map((count, axis) => (box.to[axis] - box.from[axis]) / count), ring = 2 * (width + depth);
		const pieces = [];
		// 向かい合う 2 面は、1 つの箱にまとめる。
		const add = (spans, faces) => {
			const from = box.from.slice(), to = box.to.slice();
			for (const [axis, index] of spans) [from[axis], to[axis]] = [box.from[axis] + step[axis] * index, box.from[axis] + step[axis] * (index + 1)];
			pieces.push(settled({ ...box, from, to, faces: Object.fromEntries(Object.entries(faces).map(([side, tint]) => [side, { tint: first + tint, rotation: 0 }])) }));
		};
		for (let row = 0; row < height; row++) {
			const y = [1, height - 1 - row], at = row * ring;
			// 車の前は -z。乗る人の右は +x で、前から見た絵では左になる。
			for (let x = 0; x < width; x++) add([[0, x], y], { north: at + width - 1 - x, south: at + width + x });
			for (let z = 0; z < depth; z++) add([[2, z], y], { east: at + 2 * width + depth - 1 - z, west: at + 2 * width + depth + z });
		}
		for (let z = 0; z < depth; z++) {
			for (let x = 0; x < width; x++) {
				const at = height * ring + (depth - 1 - z) * width + width - 1 - x;
				add([[0, x], [2, z]], { up: at, down: at + width * depth });
			}
		}
		return { pieces, next: first + height * ring + 2 * width * depth };
	}

	/** 腕の箱 [box] を、細い腕のスキン（幅 3 ピクセル）の太さにしたもの。体の側は動かさない。 */
	function slimmed(box) {
		const from = box.from.slice(), to = box.to.slice(), narrower = (to[0] - from[0]) / 4;
		if (box.name.includes('右')) to[0] -= narrower;
		else from[0] += narrower;
		return { ...box, from, to };
	}

	/** 人形 [doll] の、首の付け根の位置。頭の箱の、底の中心。 */
	function neckOf(doll) {
		const { from, to, rotation } = boxOf(doll[DOLL_HEAD], { errors: [] });
		return turned([(from[0] + to[0]) / 2, from[1], (from[2] + to[2]) / 2], rotation);
	}

	/** 座面の中心が [at] で、姿勢が [pose] の人形の箱。[pixel] は、スキンの 1 ピクセルの大きさ（モデルの単位）。 */
	function posed(at, pose, pixel) {
		// 関節 [joint] から、[angle] 度の向きへ [length] ピクセル進んだ位置。0 度が真下、90 度が前。
		const along = (joint, length, angle) => {
			const radians = angle * Math.PI / 180;
			return [joint[0], joint[1] - length * pixel * Math.cos(radians), joint[2] - length * pixel * Math.sin(radians)];
		};
		// 関節 [origin] で回す箱。[low] と [high] は、関節から測った上下の端。
		const part = (name, origin, [width, depth], low, high, angle) => ({
			name, origin, angle,
			from: [origin[0] - width / 2 * pixel, origin[1] + low * pixel, origin[2] - depth / 2 * pixel],
			to: [origin[0] + width / 2 * pixel, origin[1] + high * pixel, origin[2] + depth / 2 * pixel],
		});
		const waist = [at[0], at[1] + HIP * pixel, at[2]], neck = along(waist, -12, -pose.lean), chest = along(waist, -10, -pose.lean);
		const parts = [part(DUMMY_BODY, waist, [8, 4], 0, 12, -pose.lean), part(DOLL_HEAD, neck, [8, 8], 0, 8, 0)];
		for (const [side, sign] of [['右', 1], ['左', -1]]) {
			const hip = [waist[0] + sign * pose.apart * pixel, waist[1], waist[2]], shoulder = [chest[0] + sign * 6 * pixel, chest[1], chest[2]];
			// ひじとひざの先は、ほんの少し細くする。同じ太さだと、曲げた関節で面が重なってちらつく。
			parts.push(
				part(`足 ${side}`, hip, [4, 4], -6, 0, pose.thigh),
				part(`足 ${side} 先`, along(hip, 6, pose.thigh), [3.9, 3.9], -6, 0, pose.thigh - pose.knee),
				part(`腕 ${side}`, shoulder, [4, 4], -4, 2, pose.arm),
				part(`腕 ${side} 先`, along(shoulder, 4, pose.arm), [3.9, 3.9], -6, 0, pose.arm + pose.elbow),
			);
		}
		return parts;
	}

	/** 人形 [doll] のいまの姿勢。腕と足は、右側で測る。 */
	function poseOf(doll, pixel) {
		const angle = name => doll[name].rotation[0], middle = name => (doll[name].from[0] + doll[name].to[0]) / 2;
		return {
			lean: round(-angle(DUMMY_BODY), 1),
			arm: round(angle('腕 右'), 1),
			elbow: round(angle('腕 右 先') - angle('腕 右'), 1),
			thigh: round(angle('足 右'), 1),
			knee: round(angle('足 右') - angle('足 右 先'), 1),
			apart: round((middle('足 右') - middle(DUMMY_BODY)) / pixel, 2),
		};
	}

	/** 乗る人の、スキンの 1 ピクセルの大きさ（モデルの単位）。 */
	const pixelIn = settings => SKIN_PIXEL * settings.rider_scale / unitOf(settings);

	// --- 面を整理する ---------------------------------------------------------------------------

	/** 箱の回転 [rotation] を、点 [point] に掛けた位置。[back] なら、回転を戻した位置。回転がなければ、そのまま。 */
	function turned(point, rotation, back = false) {
		if (!rotation) return point;
		const { axis, origin } = rotation, [a, b] = [(axis + 1) % 3, (axis + 2) % 3];
		const angle = (back ? -rotation.angle : rotation.angle) * Math.PI / 180, cos = Math.cos(angle), sin = Math.sin(angle);
		const [p, q] = [point[a] - origin[a], point[b] - origin[b]], result = point.slice();
		result[a] = origin[a] + p * cos - q * sin;
		result[b] = origin[b] + p * sin + q * cos;
		return result;
	}

	/**
	 * どこからも見えない面を除く。[boxes] を書き換える。除くのは、次の 2 つ。
	 *   - 面積のない面（厚みのない板の、縁の面）。
	 *   - ほかの箱の中に隠れている面。面の四隅がその箱の中（表面を含む）にあり、面のすぐ外側もその箱の中にあるもの。
	 *     表面が揃っているだけの面（すぐ外側が箱の外）は、見えるので残す。
	 * 隠す側になれるのは、6 面すべてに不透明な絵を貼った箱だけ。箱は回っていてもよい。
	 */
	function removeHidden(boxes) {
		const EDGE = 1e-4, BEYOND = 0.01, opaque = new Map();
		const isOpaque = texture => {
			if (!opaque.has(texture)) {
				const { data } = pixelsOf(texture).image;
				let clear = false;
				for (let at = 3; at < data.length && !clear; at += 4) clear = data[at] < 255;
				opaque.set(texture, !clear);
			}
			return opaque.get(texture);
		};
		const solids = boxes.filter(box => SIDES.every(side => box.faces[side] && !box.faces[side].material.glass && isOpaque(box.faces[side].material.texture)));
		const within = (point, box, margin) => {
			const local = turned(point, box.rotation, true);
			return [0, 1, 2].every(axis => box.from[axis] - margin <= local[axis] && local[axis] <= box.to[axis] + margin);
		};
		for (const box of boxes) {
			for (const side of Object.keys(box.faces)) {
				const [axis, positive] = NORMAL[side], [b, c] = [(axis + 1) % 3, (axis + 2) % 3];
				if (box.to[b] - box.from[b] < EDGE || box.to[c] - box.from[c] < EDGE) {
					delete box.faces[side];
					continue;
				}
				const at = (positive ? box.to : box.from)[axis];
				const point = (along, u, v) => {
					const result = [];
					result[axis] = along;
					result[b] = u;
					result[c] = v;
					return turned(result, box.rotation);
				};
				const corners = [box.from, box.to].flatMap(low => [box.from, box.to].map(high => point(at, low[b], high[c])));
				const beyond = point(at + (positive ? BEYOND : -BEYOND), (box.from[b] + box.to[b]) / 2, (box.from[c] + box.to[c]) / 2);
				const hidden = solids.some(other => other !== box && within(beyond, other, -EDGE) && corners.every(corner => within(corner, other, EDGE)));
				if (hidden) delete box.faces[side];
			}
		}
	}

	/** 色の違う面が、同じ向きでごく近くに重なっている箱の組。離れて見たときにちらつく。 */
	function flickering(boxes) {
		const pairs = new Map();
		// 左に写した箱は、右側の箱と同じ組になるので見ない。
		const flat = boxes.filter(box => !box.rotation && !box.copy);
		flat.forEach((one, index) => {
			for (const other of flat.slice(index + 1)) {
				for (const side in one.faces) {
					if (!other.faces[side] || one.faces[side].material.texture === other.faces[side].material.texture) continue;
					const [axis, positive] = NORMAL[side], end = positive ? 'to' : 'from';
					if (Math.abs(one[end][axis] - other[end][axis]) >= FLICKER - 1e-6) continue;
					const overlaps = [0, 1, 2].every(along => along === axis
						|| Math.min(one.to[along], other.to[along]) - Math.max(one.from[along], other.from[along]) > 0.05);
					if (!overlaps || pairs.has(one.cube.uuid + other.cube.uuid)) continue;
					// 箱の名前が同じでも見分けられるよう、素材も添える。
					const label = box => `「${box.name}」（${box.faces[side].material.name}）`;
					pairs.set(one.cube.uuid + other.cube.uuid, { label: `${label(one)}と${label(other)}`, cubes: [one.cube, other.cube] });
				}
			}
		});
		return [...pairs.values()];
	}

	// --- テクスチャ -----------------------------------------------------------------------------

	function pixelsOf(texture) {
		const canvas = document.createElement('canvas');
		canvas.width = texture.width;
		canvas.height = texture.height;
		const context = canvas.getContext('2d');
		context.drawImage(texture.canvas || texture.img, 0, 0);
		return { canvas, context, image: context.getImageData(0, 0, canvas.width, canvas.height) };
	}

	/** [texture] で一番多く使われている、透明でない色。 */
	function mainColor(texture) {
		const { data } = pixelsOf(texture).image, counts = new Map();
		let best = 0xFFFFFF, most = 0;
		for (let at = 0; at < data.length; at += 4) {
			if (data[at + 3] < 128) continue;
			const color = data[at] << 16 | data[at + 1] << 8 | data[at + 2];
			const count = (counts.get(color) || 0) + 1;
			counts.set(color, count);
			if (count > most) [best, most] = [color, count];
		}
		return best;
	}

	/** [r, g, b] の色を、1 つの数にする。 */
	const rgb = color => color[0] << 16 | color[1] << 8 | color[2];

	const brightness = (r, g, b) => r * 0.299 + g * 0.587 + b * 0.114;

	const channelsOf = color => [color >> 16, color >> 8 & 255, color & 255];

	/** [texture] の濃淡だけを残し、明るさが [level]（決めなければ、一番多い色の明るさ）の所を [color] に置き換えた絵。 */
	function recolored(texture, color, level = brightness(...channelsOf(mainColor(texture)))) {
		const { canvas, context, image } = pixelsOf(texture), { data } = image;
		for (let at = 0; at < data.length; at += 4) {
			const ratio = level > 0 ? brightness(data[at], data[at + 1], data[at + 2]) / level : 1;
			data[at] = Math.min(255, (color >> 16) * ratio);
			data[at + 1] = Math.min(255, (color >> 8 & 255) * ratio);
			data[at + 2] = Math.min(255, (color & 255) * ratio);
		}
		context.putImageData(image, 0, 0);
		return canvas;
	}

	/**
	 * 同じ色に塗る絵 [textures] を、ゲームで塗装するための白い絵にするときの基準。
	 * [level] は白にする明るさ、[color] は最初に掛ける色。
	 *
	 * ゲームは絵に色を掛けるので、絵より明るくはできない。一番多い色を白にすると、それより明るい濃淡が消えるので、
	 * 明るい所を白にする。その分だけ [color] を明るくして、一番多い色は元の絵と同じに見えるようにする。
	 */
	function shadesOf(textures) {
		const main = channelsOf(mainColor(textures[0])), own = brightness(...main), counts = Array(256).fill(0);
		let total = 0;
		for (const texture of textures) {
			const { data } = pixelsOf(texture).image;
			for (let at = 0; at < data.length; at += 4) {
				if (data[at + 3] < 128) continue;
				counts[Math.floor(brightness(data[at], data[at + 1], data[at + 2]))]++;
				total++;
			}
		}
		let brightest = 255;
		for (let passed = counts[brightest]; brightest > 0 && passed <= total * STRAY;) passed += counts[--brightest];
		// 掛ける色は 255 までなので、鮮やかな色ほど、明るくできる幅は小さい。
		const gain = own > 0 ? Math.max(1, Math.min(brightest / own, 255 / Math.max(...main))) : 1;
		return { level: own * gain, color: rgb(main.map(value => Math.round(value * gain))) };
	}

	function solid([r, g, b]) {
		const canvas = document.createElement('canvas');
		canvas.width = canvas.height = 16;
		const context = canvas.getContext('2d');
		context.fillStyle = `rgb(${r}, ${g}, ${b})`;
		context.fillRect(0, 0, 16, 16);
		return canvas;
	}

	const hex = color => '#' + color.toString(16).toUpperCase().padStart(6, '0');

	// --- 書き出す内容を作る ---------------------------------------------------------------------

	const EMPTY = { type: 'minecraft:empty' };
	const flagged = (index, on, off) => ({ type: 'minecraft:condition', property: 'minecraft:custom_model_data', index, on_true: on, on_false: off });
	const chosen = (index, cases, fallback) => ({
		type: 'minecraft:select', property: 'minecraft:custom_model_data', index,
		cases: cases.map(([when, model]) => ({ when, model })), fallback,
	});

	/**
	 * いま開いている車から、書き出すファイルと、車種のファイルの中身を作る。
	 * errors があるときは書き出せない。warnings は、書き出せるが、直したほうがよいこと。
	 */
	/** 車を書き出す中身にする。[packCommons] は、書き出し先のリソースパックに入っている共通のテクスチャ（名前と色の組）。 */
	function build(packCommons = []) {
		const settings = settingsOf(Project), unit = unitOf(settings), problems = { errors: [], warnings: [], flicker: [] };
		const { errors, warnings } = problems;
		const files = {}, textures = {};
		const ref = `${CATEGORY}/${settings.id}`;
		const cm = units => Math.round(units * unit * 100);

		if (!/^[a-z0-9_]{1,32}$/.test(settings.id)) errors.push('「車の設定」で、車種 id を半角の英小文字・数字・_ で決めてください');
		if (!settings.name.trim()) errors.push('「車の設定」で、表示名を決めてください');
		if (!Number.isInteger(settings.number) || settings.number < 1) errors.push('「車の設定」の番号は、1 以上の整数にしてください');

		const body = bodyNodes().flatMap(node => boxesIn(node, problems));
		const wheels = wheelsOf(), size = sizeOf(outerBoxes(body, wheels)), seats = seatsOf();
		if (!size) errors.push('車体の箱がありません');
		if (!wheels.some(wheel => wheel.steers)) errors.push(`「${FRONT_WHEEL}」のグループがありません`);
		if (!seats.length) errors.push(`「${SEATS}」のグループに人形がありません`);
		for (const { name, cubes, doll } of seats) {
			const missing = doll ? DOLL_PARTS.filter(part => !doll[part]) : [];
			if (missing.length) errors.push(`「${name}」の人形に、${missing.map(part => `「${part}」`).join('')}の箱がありません。パネルの「乗る姿勢」で、姿勢を選び直してください`);
			if (!doll && cubes.some(cube => cube.rotation.some(angle => Math.abs(angle) > 1e-4))) {
				warnings.push(`「${name}」の人形の箱を回しても、ゲームでの姿勢は変わりません。姿勢は、パネルの「乗る姿勢」で決めてください`);
			}
		}
		if (errors.length) return { problems };

		// 車の前後の中心を、モデルの中心（z = 8）に合わせる。作る人は、中心を気にしなくてよい。
		const shift = Math.abs(size.centre - 8) < 0.05 ? 0 : 8 - size.centre;
		const move = (box, by) => ({
			...box,
			from: box.from.map((value, axis) => value + by[axis]),
			to: box.to.map((value, axis) => value + by[axis]),
			rotation: box.rotation && { ...box.rotation, origin: box.rotation.origin.map((value, axis) => value + by[axis]) },
		});
		const centred = boxes => boxes.map(box => move(box, [0, 0, shift]));

		// 絵が 1 色かどうか。
		const plainness = new Map();
		const isPlain = texture => {
			if (!plainness.has(texture)) {
				const { data } = pixelsOf(texture).image;
				plainness.set(texture, data.every((value, at) => value === data[at % 4]));
			}
			return plainness.get(texture);
		};

		// 塗装の枠ごとの、絵を白くするときの基準。その枠の絵がなければ入れない。
		const shades = {};
		for (const slot of [SLOT.body, SLOT.sub]) {
			const painted = Texture.all.filter(texture => materialOf(texture).slot === slot);
			if (painted.length) shades[slot] = shadesOf(painted);
		}

		// 共通のテクスチャの、色ごとの名前。同じ色がいくつもあれば、このプラグインが決めている名前を先に使う。
		const palette = new Map();
		for (const [name, color] of [...Object.entries(COMMON_COLORS), ...packCommons]) {
			if (!palette.has(rgb(color))) palette.set(rgb(color), name);
		}
		// 共通のテクスチャのうち、この車が使うものと、1 色なのに共通のテクスチャに同じ色がなかった素材。
		const commons = new Set(), uncommon = new Map();
		/** 素材 [material] が共通のテクスチャで足りるなら、その名前。足りなければ null。 */
		const commonOf = material => {
			if (material.rim || !isPlain(material.texture)) return null;
			const now = pixelsOf(material.texture).image.data.slice(0, 4);
			if (now[3] !== 255) return null;
			// 同じ枠のほかの絵より暗ければ、白では足りない。
			if (shades[material.slot]) return brightness(...now) >= shades[material.slot].level ? material.common : null;
			const color = rgb(now);
			if (material.common && (color === rgb(COMMON_COLORS[material.common]) || (material.was && color === rgb(material.was)))) return material.common;
			if (!palette.has(color)) uncommon.set(material.file, { name: material.name, color });
			return palette.get(color) ?? null;
		};
		/** 素材 [material] のテクスチャを、モデルから指すときの名前。車ごとの絵が要るなら、書き出すものに加える。 */
		const useTexture = material => {
			if (material.dummy) errors.push('座席の人形の素材が、車の部品に使われています');
			const common = commonOf(material);
			if (common) {
				commons.add(common);
				return `${COMMON}/${common}`;
			}
			textures[material.file] ??= material;
			return `${ref}/${material.file}`;
		};
		/** 点灯した [lamp] のテクスチャを、モデルから指すときの名前。 */
		const useGlow = lamp => {
			const { color } = LAMPS[lamp], common = LAMPS[lamp].common ?? palette.get(rgb(color));
			if (common) {
				commons.add(common);
				return `${COMMON}/${common}`;
			}
			files[`textures/${ref}/lamp_${lamp}_on.png`] = solid(color);
			return `${ref}/lamp_${lamp}_on`;
		};

		/** [boxes] のうち [pick] に合う面を、モデル 1 つ分の JSON にする。面がなければ null。 */
		const model = (boxes, pick = () => true, { glow = false } = {}) => {
			const used = {}, elements = [];
			for (const drawn of boxes) {
				const box = settled(drawn), faces = {};
				for (const side of SIDES) {
					const face = box.faces[side];
					if (!face || !pick(face.material)) continue;
					const { material } = face;
					const key = glow ? `lamp_${material.lamp}_on` : material.file;
					used[key] ??= glow ? useGlow(material.lamp) : useTexture(material);
					// 1 色の素材は、箱の大きさに関係なく、絵の全体を貼る。
					const plain = glow || (Object.hasOwn(MATERIALS, material.name) && isPlain(material.texture));
					const resolution = [Project.texture_width, Project.texture_height];
					const uv = plain ? [0, 0, 16, 16] : face.uv.map((value, index) => round(Math.clamp(value * 16 / resolution[index % 2], 0, 16)));
					faces[side] = { uv, texture: '#' + key };
					if (face.rotation && !plain) faces[side].rotation = face.rotation;
					if (!glow && material.slot !== undefined) faces[side].tintindex = material.slot;
				}
				if (!Object.keys(faces).length) continue;
				const element = { name: box.name, from: box.from.map(value => round(value)), to: box.to.map(value => round(value)) };
				if ([...element.from, ...element.to].some(value => value < -16 || value > 32)) {
					errors.push(`「${box.name}」が、モデルを置ける範囲からはみ出しています。車を小さく作って「大きさの倍率」を上げてください`);
				}
				if (box.rotation) element.rotation = { angle: round(box.rotation.angle), axis: 'xyz'[box.rotation.axis], origin: box.rotation.origin.map(value => round(value)) };
				if (glow) element.light_emission = 15;
				element.faces = faces;
				elements.push(element);
			}
			if (!elements.length) return null;
			return { format_version: '1.21.6', parent: `${ref}/base`, textures: used, elements };
		};
		const base = paint();
		// 色の枠ごとの、表示名と最初の色。
		const slots = {
			[SLOT.body]: { name: 'ボディ', color: shades[SLOT.body]?.color ?? 0xFFFFFF },
			[SLOT.rim]: { name: 'ホイール', color: RIM_COLOR },
			[SLOT.sub]: { name: 'サブカラー', color: shades[SLOT.sub]?.color ?? 0xFFFFFF },
		};
		// どのモデルにも付ける色の一覧。どの枠を使うかは、すべてのモデルができてから決まるので、最後に入れる。
		const tints = [];
		// 車体のポリゴン（箱）の数。付け替えパーツは、いちばん多い選択肢で数える。
		let boxes = 0;
		const save = (name, json) => { files[`models/${ref}/${name}.json`] = json; };
		const shown = name => ({ type: 'minecraft:model', model: `minecraft:${ref}/${name}`, tints });
		const add = (name, json) => {
			save(name, json);
			return shown(name);
		};

		/** 姿勢を決めた座席の人形を、[car] に足す。そういう座席がなければ、[car] のまま。 */
		const withDolls = car => {
			const cases = [];
			// 箱 [each] から、人形のモデルを 1 つ作る。[each] は、箱と、その大きさ（ピクセル）の組。色の番号は [first] から始める。
			const draw = (name, each, first = 0) => {
				let next = first;
				const elements = each.flatMap(([box, size]) => {
					const made = skinned(box, size, next);
					next = made.next;
					return made.pieces;
				}).map(piece => ({
					from: piece.from.map(value => round(value)), to: piece.to.map(value => round(value)),
					...(piece.rotation ? { rotation: { angle: round(piece.rotation.angle), axis: 'xyz'[piece.rotation.axis], origin: piece.rotation.origin.map(value => round(value)) } } : {}),
					faces: Object.fromEntries(Object.entries(piece.faces).map(([side, { tint }]) => [side, { uv: [0, 0, 16, 16], texture: '#white', tintindex: tint }])),
				}));
				const texture = `${COMMON}/white`;
				commons.add('white');
				// 塗装の番号を詰める処理に入らないよう、文章にして持つ。
				files[`models/${ref}/${name}.json`] = modelText({ format_version: '1.21.6', parent: `${ref}/base`, textures: { white: texture, particle: texture }, elements });
				return {
					model: { type: 'minecraft:model', model: `minecraft:${ref}/${name}`, tints: Array.from({ length: next }, (_, index) => ({ type: 'custom_model_data', index, default: 0x888888 })) },
					next, elements,
				};
			};
			for (const [index, { name, doll }] of seats.entries()) {
				if (!doll) continue;
				const boxes = names => names.map(part => move(boxOf(doll[part], problems), [0, 0, shift]));
				const trunk = draw(`doll_${index + 1}`, boxes(DOLL_TRUNK).map(box => [box, box.name === DUMMY_BODY ? [8, 12, 4] : [4, 6, 4]]));
				const arms = draw(`doll_${index + 1}_arms`, boxes(DOLL_ARMS).map(box => [box, [4, 6, 4]]), trunk.next);
				const slim = draw(`doll_${index + 1}_slim_arms`, boxes(DOLL_ARMS).map(box => [slimmed(box), [3, 6, 4]]), trunk.next);
				if ([trunk, arms, slim].some(({ elements }) => elements.some(({ from, to }) => [...from, ...to].some(value => value < -16 || value > 32)))) {
					errors.push(`「${name}」の人形が、モデルを置ける範囲からはみ出しています。車を小さく作って「大きさの倍率」を上げてください`);
				}
				cases.push([String(index + 1), { type: 'minecraft:composite', models: [trunk.model, flagged(SLIM_ARMS, slim.model, arms.model)] }]);
			}
			if (!cases.length) return car;
			// 頭は、首の付け根を中心に回す。1 ピクセルを 1 単位にして、大きさはプラグインが決める。
			const head = draw('doll_head', [[{ name: DOLL_HEAD, from: [4, 8, 4], to: [12, 16, 12], rotation: null }, [8, 8, 8]]]);
			return flagged(DOLL_ONLY, chosen(0, cases, head.model), car);
		};

		// 車体。窓は、向こう側が先に描かれるよう、別のモデルにして最後に重ねる。
		const visible = centred(body);
		removeHidden(visible);
		const parts = [];
		const bodyModel = model(visible, material => !material.glass);
		if (bodyModel) {
			bodyModel.textures.particle = useTexture(base ? materialOf(base) : visible[0].faces[Object.keys(visible[0].faces)[0]].material);
			boxes += bodyModel.elements.length;
			parts.push(add('body', bodyModel));
		}
		problems.flicker = flickering(visible);

		// タイヤ。形は前輪のものを使い、後輪は位置だけを使う。
		const front = wheels.find(wheel => wheel.steers);
		const tyre = [];
		eachCube(front.group, cube => tyre.push(boxOf(cube, problems)));
		/** 中心が [centre] にあるタイヤ 1 本分の [boxes] を、モデルの中心に置いたもの（lone）と、車のそれぞれの位置に置いたもの（placed）。 */
		const laid = (boxes, centre) => {
			const lone = [], placed = [];
			// 見えない面は、1 本だけのタイヤと、車に付いたタイヤとで違う。面の一覧を、箱ごとに持たせる。
			const own = box => ({ ...box, faces: { ...box.faces } });
			// 1 本だけのタイヤは、外側（+x）だけを作る。左に付くタイヤは、サーバーのプラグインが裏返して表示する。
			for (const box of boxes) lone.push(own(move(box, centre.map(value => 8 - value))));
			for (const wheel of wheels) {
				const central = isCentral(wheel), at = central ? [8, wheel.centre[1], wheel.centre[2]] : wheel.centre;
				for (const box of boxes) {
					const there = own(move(box, at.map((value, axis) => value - centre[axis] + (axis === 2 ? shift : 0))));
					placed.push(there);
					if (!central) placed.push(mirrored(there));
				}
			}
			removeHidden(lone);
			removeHidden(placed);
			return { lone, placed };
		};
		for (const wheel of wheels) {
			if (Math.abs(wheel.radius - front.radius) > 0.05 || Math.abs(wheel.width - front.width) > 0.05) warnings.push(`「${wheel.group.name}」の大きさが前輪と違います。ゲームでは、すべてのタイヤが前輪の形になります`);
			if (Math.abs(wheel.bottom) * unit >= 0.01) warnings.push(`「${wheel.group.name}」が地面${wheel.bottom > 0 ? 'から' : 'に'} ${Math.abs(cm(wheel.bottom))} cm ${wheel.bottom > 0 ? '浮いて' : '埋まって'}います。パネルの「タイヤを地面に付ける」で直せます`);
		}
		// ホイールの種類。リムの絵 1 枚が、前輪の形のままの 1 種類。「ホイール」のグループの中のグループ 1 つが、形ごと違う 1 種類。
		const kinds = Texture.all.map(materialOf).filter(material => material.rim).map(material => ({ ...material.rim, material }));
		for (const group of Outliner.root.filter(node => isWheelShapes(node) && node.export !== false).flatMap(group => group.children)) {
			if (group.export === false) continue;
			if (!(group instanceof Group)) {
				if (group instanceof Cube) errors.push(`「${WHEEL_SHAPES}」の中の箱「${group.name}」は、「<id> <表示名>」という名前のグループに入れてください`);
				continue;
			}
			const choice = choiceName(group.name), measured = measureWheel(group);
			if (!choice || kinds.some(kind => kind.id === choice.id && kind.boxes)) {
				errors.push(`「${WHEEL_SHAPES}」の中のグループ「${group.name}」は、「deep ディープ」のように、重ならない半角の id と表示名を並べた名前にしてください`);
				continue;
			}
			if (!measured) {
				errors.push(`「${WHEEL_SHAPES}」の中のグループ「${group.name}」に、箱がありません`);
				continue;
			}
			if (Math.abs(measured.radius - front.radius) > 0.05) warnings.push(`「${WHEEL_SHAPES}」の「${group.name}」の半径が前輪と違います。ゲームでは、前輪の半径で地面に付いて転がります`);
			const boxes = [];
			eachCube(group, cube => boxes.push(boxOf(cube, problems)));
			const kind = { ...choice, ...laid(boxes, measured.centre), boxes };
			// リムと同じ id なら、そのリムの種類を、この形で書き出す。
			const rim = kinds.findIndex(each => each.id === choice.id);
			if (rim < 0) kinds.push(kind);
			else kinds[rim] = choice.name === choice.id ? { ...kind, name: kinds[rim].name } : kind;
		}
		const { lone, placed } = laid(tyre, front.centre);
		// リムの絵も「ホイール」のグループもなければ、前輪の形をただ 1 つの種類にする。
		if (!kinds.length) kinds.push({ id: 'normal', name: 'ノーマル', lone, placed, boxes: tyre });
		const rimmed = shape => {
			const rims = kinds.filter(kind => !kind.boxes);
			if (rims.length) {
				const json = model(shape === 'wheels' ? placed : lone);
				// リムの絵の名前を揃え、ほかの種類では、その絵だけを差し替える。
				const used = Object.keys(json.textures).filter(key => key.startsWith('rim_'));
				for (const key of used) delete json.textures[key];
				json.textures.rim = `${ref}/${rims[0].material.file}`;
				for (const element of json.elements) for (const face of Object.values(element.faces)) if (used.includes(face.texture.slice(1))) face.texture = '#rim';
				rims.forEach(({ id, material }, index) => {
					useTexture(material);
					save(`${shape}_${id}`, index ? { parent: `${ref}/${shape}_${rims[0].id}`, textures: { rim: `${ref}/${material.file}` } } : json);
				});
			}
			for (const kind of kinds.filter(kind => kind.boxes)) {
				const json = model(shape === 'wheels' ? kind.placed : kind.lone);
				if (!json) {
					if (shape === 'wheels') errors.push(`「${WHEEL_SHAPES}」の「${kind.name}」に、テクスチャを貼った面がありません`);
					continue;
				}
				save(`${shape}_${kind.id}`, json);
			}
			const each = kinds.map(({ id }) => [id, shown(`${shape}_${id}`)]);
			return each.length > 1 ? chosen(0, each.slice(1), each[0][1]) : each[0][1];
		};
		// プラグインが車体と別に表示して転がす、タイヤ 1 本。
		parts.push(flagged(WHEELS_APART, EMPTY, rimmed('wheels')));
		const wheel = rimmed('wheel');

		// 付け替えられるパーツ。0 番はホイール、1 番はクラクション。
		const options = [
			{ name: 'ホイール', icon: 'MUSIC_DISC_STAL', choices: kinds.map(({ id, name }, index) => ({ id, name, cost: index ? 'money: 20000' : null })) },
			{
				name: 'クラクション', icon: 'GOAT_HORN', choices: [
					{ id: 'horn', name: 'ノーマル', sound: 'minecraft:item.goat_horn.sound.1' },
					{ id: 'deep', name: '低音', sound: 'minecraft:item.goat_horn.sound.6', cost: 'money: 10000' },
					{ id: 'air', name: 'エアホーン', sound: 'minecraft:item.goat_horn.sound.5', cost: 'money: 10000' },
					{ id: 'bell', name: 'ベル', sound: 'minecraft:block.bell.use', cost: 'money: 10000' },
				],
			},
		];
		groupsNamed(OPTIONS).flatMap(group => group.children).filter(node => node instanceof Group && node.export !== false).forEach(option => {
			const index = options.length, choices = [{ id: 'none', name: 'なし' }], cases = [];
			let most = 0;
			for (const group of option.children) {
				if (!(group instanceof Group) || group.export === false) {
					if (group instanceof Cube) errors.push(`「${option.name}」の中の箱「${group.name}」は、「<id> <表示名>」という名前のグループに入れてください`);
					continue;
				}
				const choice = choiceName(group.name);
				if (!choice || choices.some(({ id }) => id === choice.id)) {
					errors.push(`「${option.name}」の中のグループ「${group.name}」は、「sport スポーツ」のように、重ならない半角の id と表示名を並べた名前にしてください`);
					continue;
				}
				choices.push({ ...choice, cost: 'money: 30000' });
				const json = model(centred(boxesIn(group, problems)));
				if (!json) continue;
				most = Math.max(most, json.elements.length);
				cases.push([choice.id, add(`option${index}_${choice.id}`, json)]);
			}
			if (choices.length === 1) return;
			boxes += most;
			if (cases.length) parts.push(chosen(index, cases, EMPTY));
			options.push({ name: option.name, icon: /ウイング|エアロ/.test(option.name) ? 'ELYTRA' : 'ITEM_FRAME', choices });
		});
		if (options.length > 14) errors.push('オプションは、ホイールとクラクションを含めて 14 個までです');
		for (const option of options) if (option.choices.length > 28) errors.push(`「${option.name}」の選択肢は 28 個までです`);

		// 点灯したランプ。消えているランプを、ひと回り大きく覆う光る箱。
		for (const lamp in LAMPS) {
			const lit = visible.filter(box => usesMaterial(box, material => material.lamp === lamp)).map(box => ({
				...box, from: box.from.map(value => value - LAMP_GROW), to: box.to.map(value => value + LAMP_GROW),
			}));
			const json = model(lit, material => material.lamp === lamp, { glow: true });
			if (!json) {
				warnings.push(`「${lamp === 'head' ? 'ヘッドライト' : 'ブレーキランプ'}」の素材を使った箱がないので、点灯しません`);
				continue;
			}
			parts.push(flagged(LAMPS[lamp].flag, add(`lamp_${lamp}`, json), EMPTY));
		}
		// ハンドル。車体の中の位置に置いたものと、プラグインが別に表示して回す、回る中心を基準にしたもの。
		const steering = steeringOf(front, problems);
		const attached = steering && centred(steering.boxes), around = steering && steering.boxes.map(box => move(box, steering.centre.map(value => 8 - value)));
		const fixed = steering && model(attached, material => !material.glass);
		const pane = steering && model(attached, material => material.glass);
		if (pane && !fixed) errors.push(`「${STEERING}」のグループには、ガラスでない箱も入れてください`);
		let turning = null;
		if (fixed) {
			boxes += fixed.elements.length;
			parts.push(flagged(STEERING_APART, EMPTY, add('steering', fixed)));
			turning = add('steering_turn', model(around, material => !material.glass));
		}

		// 窓は、向こうに見える部品が先に描かれるよう、最後に置く。ハンドルに付いたガラスも、ハンドルが回らない間は、窓と一緒に描く。
		const glass = model(visible, material => material.glass), windows = [];
		if (glass) windows.push(add('glass', glass));
		if (pane) windows.push(flagged(STEERING_APART, EMPTY, add('steering_glass', pane)));
		boxes += (glass?.elements.length ?? 0) + (pane?.elements.length ?? 0);
		let car = { type: 'minecraft:composite', models: parts };
		if (turning) car = flagged(STEERING_ONLY, turning, car);
		if (windows.length) {
			const shown = windows.length > 1 ? { type: 'minecraft:composite', models: windows } : windows[0];
			parts.push(flagged(GLASS_APART, EMPTY, shown));
			car = flagged(GLASS_ONLY, shown, car);
		}
		if (pane) car = flagged(STEERING_GLASS_ONLY, add('steering_glass_turn', model(around, material => material.glass)), car);
		car = flagged(WHEEL_ONLY, wheel, car);
		car = withDolls(car);
		if (boxes > MAX_BOXES) warnings.push(`車体のポリゴン（箱）が ${boxes} 個あります。${MAX_BOXES} 個以下が目安です（多いほどゲームが重くなります。ホイールは数えません）`);

		// 画面のスロットに、斜めから見た車がちょうど収まる大きさにする。
		const whole = boundsOf(centred(outerBoxes(body, wheels)));
		const [width, length, height] = [whole.to[0] - whole.from[0], whole.to[2] - whole.from[2], whole.to[1]];
		const icon = 19 / (0.72 * (width + length));
		// スロット以外では、車の長いほうの辺が決まった大きさになるように縮める。手に持ったときは、ミニカーの大きさになる。
		// 左手は、ゲームが右手の設定を左右反対にして使う。額縁では、車を真上から見た向きで飾る。
		const sized = size => Array(3).fill(round(size / Math.max(width, length)));
		const display = {
			gui: { rotation: [24, 135, 0], translation: [0, round((8 - height / 2) * icon), 0], scale: [icon, icon, icon].map(value => round(value)) },
			ground: { scale: sized(DROPPED_SIZE) },
			fixed: { rotation: [-90, 45, 0], translation: [0, 0, -4], scale: sized(FRAMED_SIZE) },
			thirdperson_righthand: { rotation: [12, 33, 34], scale: sized(HELD_SIZE) },
			firstperson_righthand: { rotation: [15, 118, 0], translation: [5.25, 2.5, 0], scale: sized(SEEN_SIZE) },
			head: { translation: [0, 8.5, 0], scale: sized(WORN_SIZE) },
		};
		// Blockbench の Display の画面で決めた表示があれば、そちらを使う。
		for (const [slot, settings] of Object.entries(Project.display_settings || {})) {
			const chosen = settings?.export?.();
			if (chosen) display[slot] = chosen;
		}
		// タイヤがすべて真ん中に付くバイクは、曲がるときに傾ける。走っている車体を、プラグインが底面の中心のまわりに回せるよう、
		// 使われることのない「左手に持った、ほかの人から見た姿」を、底面の中心がモデルの原点に来る表示にしておく。
		const leans = wheels.every(isCentral);
		if (leans) display.thirdperson_lefthand = { translation: [0, 8, 0] };
		save('base', { display });

		for (const [file, material] of Object.entries(textures)) {
			const { texture } = material;
			for (const length of [texture.width, texture.height]) {
				if (length < 16 || length & length - 1) {
					warnings.push(`テクスチャ「${texture.name}」の大きさは、16・32・64・128 のどれかにしてください（いまは ${texture.width}×${texture.height}）`);
					break;
				}
			}
			const shade = shades[material.slot];
			files[`textures/${ref}/${file}.png`] = shade ? recolored(texture, 0xFFFFFF, shade.level) : pixelsOf(texture).canvas;
		}

		// 座席。人形の頭が、屋根などに当たっていないかも確かめる。
		const ahead = z => (8 - z - shift) * unit;
		const seatLines = seats.map(({ name, at, doll }) => {
			const scale = settings.rider_scale / unit, neck = doll && neckOf(doll);
			// 頭の中心の高さは、座面から 1.05 ブロック、首から 4 ピクセル。
			const face = neck ? [neck[0], neck[1] + 4 * SKIN_PIXEL * scale, neck[2]] : [at[0], at[1] + 1.05 * scale, at[2]];
			const head = { from: [face[0] - 0.235 * scale, face[1] - 0.15 * scale, face[2] - 0.235 * scale], to: [face[0] + 0.235 * scale, face[1] + 0.15 * scale, face[2] + 0.235 * scale] };
			const hit = body.find(box => !box.rotation && !usesMaterial(box, material => material.glass)
				&& [0, 1, 2].every(axis => box.from[axis] < head.to[axis] && head.from[axis] < box.to[axis]));
			if (hit) warnings.push(`「${name}」の人の頭が「${hit.name}」に当たっています。座席を下げるか、「乗る人の大きさ」を小さくしてください`);
			return {
				right: (at[0] - 8) * unit, up: at[1] * unit, forward: ahead(at[2]),
				doll: neck && { right: (neck[0] - 8) * unit, up: neck[1] * unit, forward: ahead(neck[2]) },
			};
		});

		const placesOf = wheel => (isCentral(wheel) ? [0] : [1, -1]).map(side => ({ right: side * (wheel.centre[0] - 8) * unit, forward: (8 - wheel.centre[2] - shift) * unit, steers: wheel.steers }));
		// 塗る面がある色の枠だけを、車種のファイルに書く。面の番号も、詰めた後の順番に合わせる。
		const painted = Object.values(files).flatMap(file => file.elements ?? []).flatMap(element => Object.values(element.faces)).filter(face => face.tintindex !== undefined);
		const usedSlots = Object.values(SLOT).filter(slot => painted.some(face => face.tintindex === slot));
		for (const face of painted) face.tintindex = usedSlots.indexOf(face.tintindex);
		const colors = usedSlots.map(slot => slots[slot]);
		tints.push(...colors.map(({ color }, index) => ({ type: 'minecraft:custom_model_data', index, default: color })));

		const config = configOf(settings, {
			size: { width: size.width * unit, length: size.length * unit, height: size.height * unit },
			seats: seatLines, radius: front.centre[1] * unit, places: wheels.flatMap(placesOf), glass: !!glass, colors, options,
			steering: fixed && {
				right: (steering.centre[0] - 8) * unit, up: steering.centre[1] * unit, forward: (8 - steering.centre[2] - shift) * unit, tilt: steering.tilt, turn: steering.turn, glass: !!pane,
			},
			lean: leans && BIKE_LEAN,
		});
		// 共通のテクスチャにない色には、いちばん近い色を添える。
		const near = color => [...palette].map(([other, name]) => ({ name, color: other, far: [16, 8, 0].reduce((sum, shift) => sum + ((color >> shift & 255) - (other >> shift & 255)) ** 2, 0) }))
			.reduce((best, each) => each.far < best.far ? each : best);
		return { problems, settings, files, config, boxes, car, commons: [...commons], uncommon: [...uncommon.values()].map(each => ({ ...each, near: near(each.color) })) };
	}

	const quoted = text => /^[^\s\-?:,\[\]{}#&*!|>'"%@`][^:#,\[\]{}'"]*$/.test(text) && !/^(true|false|null|yes|no|on|off|~|[\d.+-]+)$/i.test(text.trim())
		? text : `'${text.replaceAll("'", "''")}'`;

	// 書き出した車種のファイルの先頭に付ける説明。
	const VEHICLE_FILE_NOTE = '# サーバーの plugins/Man10Vehicle/vehicles/ に、このファイルを置いてください。ファイルの名前が、車種の名前になります。\n';

	/** この車種の設定。サーバーの vehicles フォルダに置く、車種のファイルの中身。 */
	function configOf(settings, { size, seats, radius, places, glass, steering, lean, colors, options }) {
		const number = value => String(round(value, 2));
		const snug = value => String(round(Math.ceil(value * 20 - 0.6) / 20, 2));
		const spot = ({ right, up, forward }) => `right: ${number(right)}, up: ${number(up)}, forward: ${number(forward)}`;
		const lines = [
			`name: ${quoted(settings.name.trim())}`,
			`custom_model_data: ${settings.number}`,
			`scale: ${settings.scale}`,
			`size: { width: ${snug(size.width)}, length: ${snug(size.length)}, height: ${snug(size.height)} }`,
			'seats:',
			...seats.map(seat => `  - { ${spot(seat)}${seat.doll ? `, doll: { ${spot(seat.doll)} }` : ''} }`),
			`rider_scale: ${settings.rider_scale}`,
			'performance:',
			`  max_speed_kmh: ${settings.max_speed_kmh}`,
			`  zero_to_100_seconds: ${settings.zero_to_100_seconds}`,
			`  turning_radius: ${settings.turning_radius}`,
			`  braking_distance: ${settings.braking_distance}`,
			`durability: ${settings.durability}`,
			`price: { ticket: ${settings.price} }`,
			'wheels:',
			`  radius: ${round(radius, 3)}`,
			'  places:',
			...places.map(place => `    - { right: ${number(place.right)}, forward: ${number(place.forward)}${place.steers ? ', steers: true' : ''} }`),
			...(glass ? ['glass: true'] : []),
			...(steering ? [`steering: { right: ${number(steering.right)}, up: ${number(steering.up)}, forward: ${number(steering.forward)}, tilt: ${round(steering.tilt, 1)}${steering.turn ? `, turn: ${steering.turn}` : ''}${steering.glass ? ', glass: true' : ''} }`] : []),
			...(lean ? [`lean: ${lean}`] : []),
			...(colors.length ? ['colors:'] : []),
			...colors.map(({ name, color }) => `  - { name: ${quoted(name)}, default: '${hex(color)}' }`),
			'options:',
		];
		for (const option of options) {
			lines.push(`  - name: ${quoted(option.name)}`, `    icon: ${option.icon}`, '    choices:');
			for (const { id, name, sound, cost } of option.choices) {
				lines.push(`      - { id: ${quoted(id)}, name: ${quoted(name)}${sound ? `, sound: '${sound}'` : ''}${cost ? `, cost: { ${cost} }` : ''} }`);
			}
		}
		return lines.join('\n') + '\n';
	}

	// --- リソースパックへ書き込む ---------------------------------------------------------------

	// 車を登録するアイテムと、登録のない番号で表示するもの（ゲームの元の見た目）。
	const ITEM = 'golden_shovel';
	const UNREGISTERED = { type: 'minecraft:model', model: 'minecraft:item/golden_shovel' };

	// 1 行に書く色の一覧の、最も短い長さ。人形のモデルは 1000 以上の色を受け取るので、1 色ずつ改行すると、ファイルがとても長くなる。
	const LONG_TINTS = 50;

	/** [value] を、[step] で字下げした JSON の文章にする。長い色の一覧（tints）だけは、1 行にまとめる。 */
	function laidOut(value, step) {
		const packed = [];
		const text = JSON.stringify(value, (key, each) => key === 'tints' && each.length >= LONG_TINTS ? `tints ${packed.push(JSON.stringify(each)) - 1}` : each, step);
		return text.replace(/("tints": )"tints (\d+)"/g, (_, key, index) => key + packed[index]);
	}

	/** 番号の登録（items/golden_shovel.json）の内容 [current] に、[number] 番として [model] を足す。ほかの番号は変えない。書き込む文章は [registered] が作る。 */
	function register(current, number, model, id) {
		const definition = current ?? { model: { type: 'minecraft:range_dispatch', property: 'minecraft:custom_model_data', entries: [], fallback: UNREGISTERED } };
		const dispatch = definition.model;
		if (dispatch?.type?.replace('minecraft:', '') !== 'range_dispatch' || !Array.isArray(dispatch.entries)) throw `items/${ITEM}.json が、番号で登録する形になっていません`;
		const same = JSON.stringify(UNREGISTERED);
		const existing = dispatch.entries.find(entry => entry.threshold === number);
		if (existing && JSON.stringify(existing.model) !== same && !JSON.stringify(existing.model).includes(`${CATEGORY}/${id}/`)) {
			const used = new Set(dispatch.entries.filter(entry => JSON.stringify(entry.model) !== same).map(entry => entry.threshold));
			let free = number;
			while (used.has(free)) free++;
			throw `${number} 番は、ほかのアイテムが使っています。「車の設定」の番号を変えてください（${free} 番は空いています）`;
		}
		if (existing) existing.model = model;
		else dispatch.entries.push({ threshold: number, model });
		// 「渡された数以下で、最も大きい番号」が選ばれるので、次の番号が空いていれば、元の見た目に戻す。
		if (!dispatch.entries.some(entry => entry.threshold === number + 1)) dispatch.entries.push({ threshold: number + 1, model: UNREGISTERED });
		dispatch.entries.sort((a, b) => a.threshold - b.threshold);
		return definition;
	}

	/** JSON の文章 [text] の [at] から始まる値の、終わりの位置。 */
	function valueEnd(text, at) {
		if (text[at] === '"') {
			for (at++; text[at] !== '"'; at++) if (text[at] === '\\') at++;
			return at + 1;
		}
		if (text[at] !== '{' && text[at] !== '[') {
			while (at < text.length && !/[\s,\]}]/.test(text[at])) at++;
			return at;
		}
		for (let depth = 0; at < text.length; at++) {
			if (text[at] === '"') at = valueEnd(text, at) - 1;
			else if (text[at] === '{' || text[at] === '[') depth++;
			else if ((text[at] === '}' || text[at] === ']') && !--depth) return at + 1;
		}
		throw 'JSON が途中で終わっています';
	}

	/** JSON の文章 [text] の [at] から始まる配列か object の、中身の値の位置。object なら、名前（key）も付く。 */
	function childrenOf(text, at) {
		const children = [], keyed = text[at] === '{', close = keyed ? '}' : ']';
		const skip = from => {
			while (/[\s,:]/.test(text[from])) from++;
			return from;
		};
		for (let next = skip(at + 1); text[next] !== close;) {
			let key;
			if (keyed) {
				const end = valueEnd(text, next);
				key = JSON.parse(text.slice(next, end));
				next = skip(end);
			}
			const end = valueEnd(text, next);
			children.push({ key, start: next, end });
			next = skip(end);
		}
		return children;
	}

	/**
	 * 番号の登録の文章 [text] の entries に、[threshold] 番の [model] を入れた文章。
	 * ほかの項目は 1 文字も変えない。項目が 1 行ずつ始まる書き方でなければ null。
	 */
	function withEntry(text, threshold, model) {
		const root = childrenOf(text, text.search(/\S/)).find(child => child.key === 'model');
		const list = childrenOf(text, root.start).find(child => child.key === 'entries');
		const entries = childrenOf(text, list.start).map(entry => ({ ...entry, text: text.slice(entry.start, entry.end) }));
		if (!entries.length) return null;
		// 字下げと改行は、いまの書き方に合わせる。
		const indents = entries.map(entry => text.slice(text.lastIndexOf('\n', entry.start) + 1, entry.start));
		const indent = indents[0], eol = text.includes('\r\n') ? '\r\n' : '\n';
		if (indents.some(each => each !== indent || /\S/.test(each))) return null;
		// entries は 3 段目なので、字下げの 3 分の 1 が 1 段分。
		const step = indent.length && indent.length % 3 === 0 ? indent.slice(0, indent.length / 3) : '  ';
		// ほかの番号が 17.0 のように書かれていれば、同じ書き方にする。
		const decimal = entries.some(entry => /"threshold"\s*:\s*-?\d+\.\d/.test(entry.text));
		const written = laidOut({ threshold, model }, step)
			.replace(/("threshold": -?\d+)(,?)$/m, (all, number, comma) => decimal ? `${number}.0${comma}` : all)
			.split('\n').join(eol + indent);
		const thresholdOf = entry => JSON.parse(entry.text).threshold;
		const existing = entries.find(entry => thresholdOf(entry) === threshold);
		if (existing) {
			// 中身が同じなら、書き方も変えない。
			if (JSON.stringify(JSON.parse(existing.text)) === JSON.stringify({ threshold, model })) return text;
			return text.slice(0, existing.start) + written + text.slice(existing.end);
		}
		const next = entries.find(entry => thresholdOf(entry) > threshold);
		if (next) return text.slice(0, next.start) + written + ',' + eol + indent + text.slice(next.start);
		const last = entries.at(-1);
		return text.slice(0, last.end) + ',' + eol + indent + written + text.slice(last.end);
	}

	/**
	 * 番号の登録（items/golden_shovel.json）の文章 [text] に、[number] 番として [model] を足した文章。
	 * ほかのアイテムと一緒に使うファイルなので、この車の項目だけを書き換え、ほかの部分は 1 文字も変えない。
	 */
	function registered(text, number, model, id) {
		const whole = definition => laidOut(definition, 2) + '\n';
		if (text === null) return whole(register(null, number, model, id));
		// 番号がほかのアイテムと重なっていないかは、ここで確かめる。
		const definition = register(JSON.parse(text), number, model, id);
		let next = withEntry(text, number, model);
		// 「渡された数以下で、最も大きい番号」が選ばれるので、次の番号が空いていれば、元の見た目に戻す。
		if (next !== null && !JSON.parse(next).model.entries.some(entry => entry.threshold === number + 1)) next = withEntry(next, number + 1, UNREGISTERED);
		return next ?? whole(definition);
	}

	/** モデルの JSON。箱は 1 つずつ 1 行に書く。 */
	function modelText(json) {
		const { elements, ...rest } = json;
		const text = JSON.stringify(rest, null, 2).replace(/\[\s+([^\[\]{}]*?)\s+\]/g, (_, inner) => `[${inner.split(',').map(value => value.trim()).join(', ')}]`);
		return (elements ? `${text.slice(0, -2)},\n  "elements": [\n${elements.map(element => '    ' + JSON.stringify(element)).join(',\n')}\n  ]\n}` : text) + '\n';
	}

	const png = canvas => Buffer.from(canvas.toDataURL('image/png').split(',')[1], 'base64');

	/** [built] を、リソースパックのフォルダ [pack] に書き込む。途中でやめることがあるので、先にすべての中身を決めてから書く。 */
	function writePack(fs, path, pack, built) {
		const { id, number } = built.settings, assets = path.join(pack, 'assets', 'minecraft'), writes = [];
		const read = file => fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : null;
		const registration = path.join(assets, 'items', ITEM + '.json');
		const current = fs.existsSync(registration) ? fs.readFileSync(registration, 'utf8') : null;
		const next = registered(current, number, built.car, id);
		if (next !== current) writes.push([registration, next]);
		// textures/man10 の絵を、ゲームに読ませるための設定。
		const atlasFile = path.join(assets, 'atlases', 'blocks.json'), atlas = read(atlasFile) ?? { sources: [] };
		if (!atlas.sources.some(source => source.source === 'man10' && source.prefix === 'man10/')) {
			atlas.sources.push({ type: 'minecraft:directory', source: 'man10', prefix: 'man10/' });
			writes.push([atlasFile, JSON.stringify(atlas, null, 2) + '\n']);
		}
		const meta = path.join(pack, 'pack.mcmeta');
		if (!fs.existsSync(meta)) writes.push([meta, JSON.stringify({ pack: { pack_format: 64, description: 'Man10Vehicle' } }, null, 2) + '\n']);
		for (const [name, content] of Object.entries(built.files)) {
			const data = content instanceof HTMLCanvasElement ? png(content) : typeof content === 'string' ? content : modelText(content);
			writes.push([path.join(assets, ...name.split('/')), data]);
		}
		// 共通のテクスチャは、Man10 のリソースパックには初めから入っている。入っていないパックにだけ足す。
		for (const name of built.commons) {
			const file = path.join(assets, 'textures', ...COMMON.split('/'), name + '.png');
			if (!fs.existsSync(file) && COMMON_COLORS[name]) writes.push([file, png(solid(COMMON_COLORS[name]))]);
		}
		writes.push([path.join(pack, `${id}.yml`), VEHICLE_FILE_NOTE + built.config]);
		for (const [file, data] of writes) {
			fs.mkdirSync(path.dirname(file), { recursive: true });
			fs.writeFileSync(file, data);
		}
		return writes.length;
	}

	const escaped = text => text.replace(/[\\`*_\[\]<>&]/g, '\\$&');

	const list = lines => [...new Set(lines)].map(line => '- ' + escaped(line)).join('\n');

	function say(title, message, icon = 'info') {
		Blockbench.showMessageBox({ title, message, icon, width: 640, buttons: ['OK'] });
	}

	// ちらつく箱を選ぶリンクの目印と、並べる数。
	const PICK = ID + '_pick', MAX_PICKS = 8;

	/** [cubes] だけを選び、一覧でも見えるようにする。 */
	function selectCubes(cubes) {
		const present = cubes.filter(cube => Cube.all.includes(cube));
		if (!present.length) return;
		if (!Modes.edit) Modes.options.edit.select();
		unselectAllElements();
		for (const cube of present) cube.markAsSelected();
		updateSelection();
		present[0].showInOutliner();
	}

	function exportCar() {
		let built;
		try {
			built = build();
		} catch (error) {
			console.error(error);
			return say('書き出せませんでした', '予想していない問題が起きました: ' + escaped(String(error)), 'error');
		}
		const { errors, warnings, flicker } = built.problems;
		if (errors.length) return say('書き出す前に、直してください', list(errors), 'error');
		const settings = built.settings;
		const notes = [];
		if (flicker.length) {
			const shown = flicker.slice(0, MAX_PICKS).map(({ label }, index) => `[${escaped(label)}](#${PICK}${index})`);
			notes.push(`- 次の箱は、色の違う面がほぼ同じ位置に重なっていて、ちらつきます。0.1 以上離してください。押すと、その箱を選びます: ${shown.join('、')}${flicker.length > MAX_PICKS ? ` ほか ${flicker.length - MAX_PICKS} 組` : ''}`);
		}
		if (warnings.length) notes.push(list(warnings));
		new Dialog({
			id: ID + '_export',
			title: `「${settings.name}」を書き出す`,
			width: 680,
			buttons: ['書き出す', 'やめる'],
			form: {
				pack: { type: 'folder', label: 'リソースパック', value: settings.exported_to || localStorage.getItem(ID + '_pack') || '', description: 'assets が入っているフォルダ。空のフォルダを選ぶと、この車だけのリソースパックになります' },
				...(notes.length ? { warnings: { type: 'info', text: `**このままでも書き出せますが、確かめてください**\n\n${notes.join('\n')}` } } : {}),
			},
			onOpen() {
				for (const link of this.object.querySelectorAll(`a[href^="#${PICK}"]`)) {
					const { cubes } = flicker[Number(link.getAttribute('href').slice(PICK.length + 1))];
					// href を残すと、Blockbench がブラウザーで開こうとする。
					link.removeAttribute('href');
					link.classList.add(PICK);
					link.addEventListener('click', () => {
						this.hide();
						selectCubes(cubes);
						Blockbench.showQuickMessage('重なっている箱を選びました。どちらかを 0.1 以上ずらしてください', 4000);
					});
				}
			},
			onConfirm({ pack }) {
				if (!pack) {
					Blockbench.showQuickMessage('リソースパックのフォルダを選んでください', 2000);
					return false;
				}
				this.hide();
				exportTo(pack);
			},
		}).show();
	}

	/** リソースパック [pack] に入っている共通のテクスチャのうち、1 色のものの名前と色。 */
	async function commonsIn(fs, path, pack) {
		const folder = path.join(pack, 'assets', 'minecraft', 'textures', ...COMMON.split('/'));
		if (!fs.existsSync(folder)) return [];
		// 動く絵（.mcmeta が付いたもの）は、1 色に見えても使わない。
		const names = fs.readdirSync(folder).filter(name => /^[a-z0-9_.-]+\.png$/.test(name) && !fs.existsSync(path.join(folder, name + '.mcmeta'))).sort();
		const found = await Promise.all(names.map(async name => {
			try {
				const image = await createImageBitmap(new Blob([fs.readFileSync(path.join(folder, name))]), { premultiplyAlpha: 'none', colorSpaceConversion: 'none' });
				const canvas = document.createElement('canvas');
				canvas.width = image.width;
				canvas.height = image.height;
				const context = canvas.getContext('2d');
				context.drawImage(image, 0, 0);
				const { data } = context.getImageData(0, 0, canvas.width, canvas.height);
				return data[3] === 255 && data.every((value, at) => value === data[at % 4]) ? [name.slice(0, -4), [data[0], data[1], data[2]]] : null;
			} catch (error) {
				console.warn(`${name}: ${error}`);
				return null;
			}
		}));
		return found.filter(Boolean);
	}

	async function exportTo(pack, confirmed = false) {
		const fs = requireNativeModule('fs', { scope: pack, message: '選んだリソースパックに、車のファイルを書き込みます。' });
		if (!fs) return;
		const path = requireNativeModule('path'), { id } = settingsOf(Project);
		const ask = message => Blockbench.showMessageBox({ title: '確認', message, icon: 'warning', buttons: ['書き込む', 'やめる'], confirm: 0, cancel: 1 }, button => {
			if (button === 0) exportTo(pack, true);
		});
		try {
			if (!confirmed) {
				const contents = fs.readdirSync(pack).filter(name => !name.startsWith('.'));
				if (contents.length && !contents.includes('assets')) return ask('このフォルダには assets がなく、リソースパックではないようです。ここに書き込みますか？');
				if (settingsOf(Project).exported_to !== pack && fs.existsSync(path.join(pack, 'assets', 'minecraft', 'models', ...CATEGORY.split('/'), id))) {
					return ask(`このリソースパックには、すでに ${escaped(id)} という車があります。上書きしますか？`);
				}
			}
			// 1 色の素材を、書き出し先に入っている共通のテクスチャに合わせるので、ここで組み立て直す。
			const packCommons = await commonsIn(fs, path, pack), built = build(packCommons);
			if (built.problems.errors.length) return say('書き出す前に、直してください', list(built.problems.errors), 'error');
			const count = writePack(fs, path, pack, built);
			// 共通のテクスチャを持たないパック（この車だけのパックなど）では、知らせても合わせようがない。
			const uncommon = packCommons.length ? built.uncommon.map(({ name, color, near }) => `${escaped(name)}（${hex(color)}。近い色は ${escaped(near.name)} ${hex(near.color)}）`) : [];
			localStorage.setItem(ID + '_pack', pack);
			Project[ID] = { ...settingsOf(Project), exported_to: pack };
			Project.saved = false;
			new Dialog({
				id: ID + '_done',
				title: '書き出しました',
				width: 720,
				singleButton: true,
				form: {
					done: { type: 'info', text: `${count} 個のファイルを書き込みました（車体のポリゴン: ${built.boxes} 個）。\n\n次の内容を、サーバーの plugins/Man10Vehicle/vehicles/${escaped(id)}.yml として保存し、/vehicle admin reload で読み込んでください。同じものを、選んだフォルダの ${escaped(id)}.yml にも保存しました。` },
					...(uncommon.length ? { uncommon: { type: 'info', text: `次の 1 色の素材は、このリソースパックの共通のテクスチャ（textures/${COMMON}）に同じ色がないので、この車のフォルダに書きました。共通の色に塗り直すと、共通のテクスチャを使います: ${uncommon.join('、')}` } } : {}),
					config: { type: 'textarea', label: `${id}.yml`, value: built.config, height: 320, share_text: true, full_width: true },
				},
			}).show();
		} catch (error) {
			console.error(error);
			say('書き出せませんでした', escaped(String(error?.message ?? error)), 'error');
		}
	}

	// --- 車の設定 -------------------------------------------------------------------------------

	const cubesOf = group => {
		const cubes = [];
		group.forEachChild(child => cubes.push(child), Cube);
		return cubes;
	};

	/** 点 [centre] を中心に、[cube] を軸ごとに [by] 倍して、[move] だけ動かす。 */
	function resize(cube, centre, by, move = [0, 0, 0]) {
		const place = point => point.map((value, axis) => round(centre[axis] + (value - centre[axis]) * by[axis] + move[axis]));
		const [from, to, origin] = [cube.from, cube.to, cube.origin].map(place);
		cube.from.V3_set(from);
		cube.to.V3_set(to);
		cube.origin.V3_set(origin);
	}

	/** タイヤを地面に付ける。[radius] と [width] を渡すと、その大きさにも変える。単位はモデルの単位。 */
	function fitWheels(radius, width) {
		for (const wheel of wheelsOf()) {
			const by = radius ? radius / wheel.radius : 1, wide = width ? width / wheel.width : 1;
			const drop = wheel.radius * by - wheel.centre[1];
			for (const cube of cubesOf(wheel.group)) resize(cube, wheel.centre, [wide, by, by], [0, drop, 0]);
		}
	}

	function editCubes(name, cubes, change) {
		Undo.initEdit({ elements: cubes });
		change();
		Canvas.updateView({ elements: cubes, element_aspects: { transform: true, geometry: true } });
		Undo.finishEdit(name, { elements: cubes });
		updateSelection();
	}

	// --- 土台 -----------------------------------------------------------------------------------

	const chassisGroup = () => Group.all.find(group => group.name === CHASSIS);

	/** 土台のいまの寸法（ブロック）。土台のない車なら null。 */
	function measureBase() {
		const group = chassisGroup(), wheels = wheelsOf();
		const front = wheels.find(wheel => wheel.steers), rear = wheels.find(wheel => !wheel.steers);
		const cubes = group ? cubesOf(group) : [];
		if (!front || !rear || !FLOORS.every(name => cubes.some(cube => cube.name === name))) return null;
		const floor = boundsOf(cubes.filter(cube => FLOORS.includes(cube.name)).map(cube => boxOf(cube, { errors: [] })));
		const unit = unitOf(settingsOf(Project)), blocks = value => round(value * unit, 2);
		return {
			wheelbase: blocks(rear.centre[2] - front.centre[2]),
			width: blocks(floor.to[0] - floor.from[0]),
			front: blocks(front.centre[2] - floor.from[2]),
			rear: blocks(floor.to[2] - rear.centre[2]),
			floor: blocks(floor.from[1]),
			diameter: blocks(front.radius * 2),
			tyre: blocks(front.width),
		};
	}

	/** 土台を [base]（ブロック）の寸法にできない理由。できるなら null。 */
	function badBase(base) {
		const unit = unitOf(settingsOf(Project)), arch = base.diameter / 2 + WHEEL_GAP * unit;
		const length = base.front + base.wheelbase + base.rear;
		if (length > 48 * unit + 1e-6) return `全長が ${round(length, 2)} ブロックになります。${round(48 * unit, 2)} ブロックより長い車は、先に「車の設定」の「大きさの倍率」を ${Math.ceil(length / 48 * 160) / 10} 以上にしてください`;
		if (base.wheelbase < arch * 2 + 0.1) return 'ホイールベースが短すぎて、前後のタイヤが重なります';
		if (Math.min(base.front, base.rear) < arch) return `フロントとリアのオーバーハングは、タイヤが収まる ${Math.ceil(arch * 100) / 100} ブロック以上にしてください`;
		if (base.width < (base.tyre + (WHEEL_INSET + WHEEL_GAP) * unit) * 2 + 0.1) return '全幅が狭すぎて、左右のタイヤが重なります';
		return null;
	}

	/** 床・タイヤ・座席の人形を、[base]（ブロック）の寸法に合わせる。[before] は、いまの寸法。 */
	function layBase(base, before) {
		const unit = unitOf(settingsOf(Project)), units = value => value / unit;
		const half = units(base.width) / 2, from = 8 - units(base.front + base.wheelbase + base.rear) / 2;
		const axles = [from + units(base.front), from + units(base.front + base.wheelbase)];
		const centre = half - WHEEL_INSET - units(base.tyre) / 2;
		const inner = centre - units(base.tyre) / 2 - WHEEL_GAP, gap = units(base.diameter) / 2 + WHEEL_GAP;
		const ends = [from, axles[0] - gap, axles[0] + gap, axles[1] - gap, axles[1] + gap, axles[1] + units(base.rear)];
		const bottom = units(base.floor);
		for (const cube of cubesOf(chassisGroup())) {
			const index = FLOORS.indexOf(cube.name);
			if (index < 0) continue;
			const wide = index % 2 ? inner : half;
			cube.from.V3_set([8 - wide, bottom, ends[index]].map(value => round(value)));
			cube.to.V3_set([8 + wide, bottom + FLOOR_THICKNESS, ends[index + 1]].map(value => round(value)));
			cube.origin.V3_set([8, bottom, (ends[index] + ends[index + 1]) / 2].map(value => round(value)));
		}
		const old = wheelsOf(), oldRear = old.find(wheel => !wheel.steers);
		const middle = (old.find(wheel => wheel.steers).centre[2] + oldRear.centre[2]) / 2;
		fitWheels(units(base.diameter) / 2, units(base.tyre));
		for (const wheel of wheelsOf()) {
			// 後輪を増やした車では、後輪どうしの間隔を保つ。
			const extra = wheel.steers ? 0 : wheel.centre[2] - oldRear.centre[2];
			const by = [8 + centre - wheel.centre[0], 0, axles[wheel.steers ? 0 : 1] + extra - wheel.centre[2]];
			for (const cube of cubesOf(wheel.group)) resize(cube, wheel.centre, [1, 1, 1], by);
		}
		const steering = steeringGroup();
		seatsOf().forEach((seat, index) => {
			const by = [(seat.at[0] - 8) * (base.width / before.width - 1), units(base.floor - before.floor), (axles[0] + axles[1]) / 2 - middle];
			for (const cube of seat.cubes) resize(cube, seat.at, [1, 1, 1], by);
			// ハンドルは、運転席と一緒に動かす。
			if (!index && steering) for (const cube of cubesOf(steering)) resize(cube, seat.at, [1, 1, 1], by);
		});
	}

	/** 土台の寸法を、画面で見ながら決める。 */
	function editBase() {
		const before = measureBase();
		if (!before) return;
		const cubes = [chassisGroup(), ...wheelsOf().map(wheel => wheel.group), steeringGroup()].filter(Boolean).flatMap(cubesOf)
			.concat(seatsOf().flatMap(seat => seat.cubes));
		const saved = cubes.map(cube => [cube, cube.from.slice(), cube.to.slice(), cube.origin.slice()]);
		const draw = () => Canvas.updateView({ elements: cubes, element_aspects: { transform: true, geometry: true } });
		const restore = () => {
			for (const [cube, from, to, origin] of saved) {
				cube.from.V3_set(from);
				cube.to.V3_set(to);
				cube.origin.V3_set(origin);
			}
		};
		// 動かすたびに元の形から計算し直して、誤差がたまらないようにする。
		const show = base => {
			restore();
			layBase(base, before);
			draw();
			refresh();
		};
		const pick = form => Object.fromEntries(Object.keys(before).map(key => [key, form[key]]));
		const slider = (key, label, min, max, step, description) => ({ [key]: { type: 'range', label, value: before[key], min, max, step, editable_range_label: true, description } });
		let kind = 'none', changed = false;
		new Dialog({
			id: ID + '_base',
			title: '土台を調整',
			width: 620,
			darken: false,
			buttons: ['決定', 'やめる'],
			form: {
				kind: { type: 'select', label: '車の種類', value: 'none', options: { none: '選ぶと、目安の寸法が入ります', ...Object.fromEntries(Object.entries(BASES).map(([key, { name }]) => [key, name])) } },
				...slider('wheelbase', 'ホイールベース', 0.8, 8, 0.05, '前輪の中心から、後輪の中心まで'),
				...slider('width', '全幅', 0.8, 4, 0.05, 'ドアミラーは含みません'),
				...slider('front', 'フロントオーバーハング', 0.2, 3, 0.05, '前輪の中心から、車の前の端まで'),
				...slider('rear', 'リアオーバーハング', 0.2, 4, 0.05, '後輪の中心から、車の後ろの端まで'),
				...slider('floor', '最低地上高', 0.05, 1.5, 0.01, '地面から床の下まで。トラックは高く、スポーツカーは低くします'),
				...slider('diameter', 'タイヤ外径', 0.2, 2, 0.02, 'ホイールではなく、タイヤの外側の直径'),
				...slider('tyre', 'タイヤ幅', 0.06, 1, 0.02),
				note: { type: 'info', text: '単位はブロックで、1 ブロック = 1 m です。作り終えたボディと内装は動かないので、先に土台を決めるのがおすすめです。' },
			},
			onOpen() {
				// 車が見えるよう、左に寄せる。
				this.object.style.left = '12px';
				// 項目名が途中で折り返さないよう、名前の欄を広げる。
				for (const node of [this.object, ...this.object.querySelectorAll('.form')]) node.style.setProperty('--max_label_width', '190px');
			},
			onFormChange(form) {
				let base = pick(form);
				if (form.kind !== kind) {
					kind = form.kind;
					if (BASES[kind]) {
						const { name, ...values } = BASES[kind];
						base = values;
						this.setFormValues(values, false);
					}
				}
				changed = true;
				if (!badBase(base)) show(base);
			},
			onConfirm(form) {
				const base = pick(form), bad = badBase(base);
				if (bad) {
					Blockbench.showQuickMessage(bad, 5000);
					return false;
				}
				restore();
				if (changed) editCubes('土台を調整する', cubes, () => layBase(base, before));
				refresh();
			},
			onCancel() {
				restore();
				draw();
				refresh();
			},
		}).show();
	}

	// --- 乗る姿勢 -------------------------------------------------------------------------------

	/** 座席ごとの姿勢を、画面で見ながら決める。決めるまでは、人形の箱は変えずに、見本だけを画面に出す。 */
	function editPose() {
		const settings = settingsOf(Project), unit = unitOf(settings), pixel = pixelIn(settings), seats = seatsOf();
		if (!seats.length) return Blockbench.showQuickMessage(`「${SEATS}」のグループに人形がありません`, 3000);
		const broken = seats.map(({ doll }) => !!doll && DOLL_PARTS.some(part => !doll[part]));
		// 画面の欄の値にした姿勢。位置はブロックで、車の設定やほかの箱と同じ測り方にする。
		const read = ({ doll, at }, index) => ({ ...(doll && !broken[index] ? poseOf(doll, pixel) : SITTING), up: round(at[1] * unit, 2), forward: round((8 - at[2]) * unit, 2) });
		const edits = seats.map((seat, index) => ({ posed: !!seat.doll, changed: false, values: read(seat, index) }));
		const partsOf = index => {
			const { values } = edits[index];
			return posed([seats[index].at[0], values.up / unit, 8 - values.forward / unit], values, pixel);
		};

		const sample = new THREE.Object3D(), material = new THREE.MeshLambertMaterial({ color: 0xe0b080 }), dark = new THREE.MeshLambertMaterial({ color: 0x6080a0 });
		Project.model_3d.add(sample);
		const clear = () => {
			for (const mesh of sample.children) mesh.geometry.dispose();
			sample.clear();
		};
		/** 変えた座席の人形を隠して、代わりに見本を出す。 */
		const draw = () => {
			clear();
			seats.forEach(({ cubes }, index) => {
				const { changed, posed: shown } = edits[index];
				for (const cube of cubes) cube.mesh.visible = cube.visibility && !(changed && shown);
				if (!changed || !shown) return;
				for (const { name, origin, angle, from, to } of partsOf(index)) {
					const size = to.map((value, axis) => value - from[axis]);
					const mesh = new THREE.Mesh(new THREE.BoxGeometry(...size), name === DUMMY_BODY || name.startsWith('足') ? dark : material);
					mesh.geometry.translate(...from.map((value, axis) => value + size[axis] / 2 - origin[axis]));
					mesh.position.set(...origin);
					mesh.rotation.x = angle * Math.PI / 180;
					sample.add(mesh);
				}
			});
		};
		const close = () => {
			clear();
			sample.removeFromParent();
			material.dispose();
			dark.dispose();
			for (const { cubes } of seats) for (const cube of cubes) if (cube.mesh) cube.mesh.visible = cube.visibility;
		};

		const KEYS = Object.keys(edits[0].values);
		const slider = (key, label, min, max, step, description) => ({ [key]: { type: 'range', label, value: edits[0].values[key], min, max, step, editable_range_label: true, description } });
		const kinds = { keep: '選ぶと、目安の姿勢が入ります', plain: 'ふつうに座る（ゲームの座り姿勢）', ...Object.fromEntries(Object.entries(POSES).map(([key, { name }]) => [key, name])) };
		let current = 0, kind = 'keep';
		new Dialog({
			id: ID + '_pose',
			title: '乗る姿勢',
			width: 620,
			darken: false,
			buttons: ['決定', 'やめる'],
			form: {
				...(seats.length > 1 ? { seat: { type: 'select', label: '座席', value: '0', options: Object.fromEntries(seats.map(({ name }, index) => [String(index), name])) } } : {}),
				kind: { type: 'select', label: '姿勢', value: 'keep', options: kinds },
				...slider('lean', '体を前に倒す', -45, 90, 1, '度。マイナスにすると、後ろにもたれます'),
				...slider('arm', '腕を上げる', -45, 180, 1, '度。0 で真下、90 でまっすぐ前'),
				...slider('elbow', 'ひじを曲げる', 0, 140, 1, '度'),
				...slider('thigh', 'ももを上げる', -45, 120, 1, '度。0 で真下、90 でまっすぐ前'),
				...slider('knee', 'ひざを曲げる', 0, 150, 1, '度'),
				...slider('apart', '足の開き', 2, 6, 0.05, 'スキンのピクセル。2 で閉じた足'),
				...slider('up', '腰の高さ', 0, 4, 0.01, '地面からお尻の下まで（ブロック）'),
				...slider('forward', '腰の前後', -4, 4, 0.01, '画面の中心から前へ（ブロック）'),
				note: { type: 'info', text: '手がハンドルに、足がステップに届くように決めます。姿勢を決めた座席では、乗った人の代わりに、その人のスキンを写した人形が表示されます。防具と、手に持った物は表示されません。頭は、乗った人が見ている向きを向きます。' },
			},
			onOpen() {
				// 車が見えるよう、左に寄せる。
				this.object.style.left = '12px';
				for (const node of [this.object, ...this.object.querySelectorAll('.form')]) node.style.setProperty('--max_label_width', '150px');
			},
			onFormChange(form) {
				const chosenSeat = Number(form.seat ?? 0);
				if (chosenSeat !== current) {
					current = chosenSeat;
					kind = 'keep';
					this.setFormValues({ kind, ...edits[current].values }, false);
					return;
				}
				const edit = edits[current];
				if (form.kind !== kind) {
					kind = form.kind;
					if (kind === 'keep') return;
					const seated = edit.values.up - (edit.posed && edit.values.thigh < STANDING ? STAND_RISE * pixel * unit : 0);
					const { name, ...pose } = POSES[kind] ?? { ...SITTING };
					const up = round(seated + (pose.thigh < STANDING ? STAND_RISE * pixel * unit : 0), 2);
					Object.assign(edit, { posed: kind !== 'plain', changed: true, values: { ...pose, up, forward: edit.values.forward } });
					this.setFormValues(edit.values, false);
				} else {
					Object.assign(edit, { posed: true, changed: true, values: Object.fromEntries(KEYS.map(key => [key, form[key]])) });
				}
				draw();
			},
			onConfirm() {
				close();
				applyPoses(seats, edits.map(({ posed: shown, changed }, index) => changed ? (shown ? partsOf(index) : sittingDoll([seats[index].at[0], edits[index].values.up / unit, 8 - edits[index].values.forward / unit], pixel)) : null));
			},
			onCancel: close,
		}).show();
	}

	/** 座面の中心が [at] の、ふつうに座る人形の箱。テンプレートの人形と同じ形。 */
	function sittingDoll(at, pixel) {
		const part = (name, from, to) => {
			const [low, high] = [from, to].map(corner => corner.map((value, axis) => at[axis] + value * pixel));
			return { name, from: low, to: high, origin: low.map((value, axis) => (value + high[axis]) / 2), angle: 0 };
		};
		return [
			part(DUMMY_BODY, [-4, 0, -2], [4, 13.6, 2]), part(DOLL_HEAD, [-4, 13.6, -4], [4, 21.6, 4]), part('足', [-4, 0, -13.6], [4, 4, -2]),
			part('腕 右', [4, 1.7, -2], [8, 13.6, 2]), part('腕 左', [-8, 1.7, -2], [-4, 13.6, 2]),
		];
	}

	/** 座席 [seats] の人形の箱を、[parts] のものに置き換える。null の座席は、そのままにする。 */
	function applyPoses(seats, parts) {
		const targets = seats.map((seat, index) => ({ ...seat, parts: parts[index] })).filter(({ parts }) => parts);
		if (!targets.length) return;
		Undo.initEdit({ elements: targets.flatMap(({ cubes }) => cubes), outliner: true, selection: true });
		const made = targets.flatMap(({ group, cubes, parts }) => {
			const texture = Object.values(cubes[0].faces).find(face => face.texture)?.texture;
			// 同じ名前の箱は作り直さず、形だけを変える。
			const left = cubes.slice();
			const placed = parts.map(({ name, from, to, origin, angle }) => {
				const found = left.findIndex(cube => cube.name === name), cube = found < 0 ? new Cube({ name, box_uv: false, autouv: 0 }) : left.splice(found, 1)[0];
				const [low, high, pivot] = [from, to, origin].map(point => point.map(value => round(value)));
				cube.extend({ from: low, to: high, origin: pivot, rotation: [round(angle, 2), 0, 0] });
				if (found < 0) {
					for (const side of SIDES) cube.faces[side].extend({ texture, uv: [0, 0, 4, 4] });
					cube.addTo(group).init();
				}
				return cube;
			});
			for (const cube of left) cube.remove();
			return placed;
		});
		Canvas.updateView({ elements: made, element_aspects: { transform: true, geometry: true, faces: true, uv: true }, selection: true });
		Undo.finishEdit('乗る姿勢を決める', { elements: made, outliner: true, selection: true });
		updateSelection();
		refresh();
	}

	function groundWheels() {
		const cubes = wheelsOf().flatMap(wheel => cubesOf(wheel.group));
		if (cubes.length) editCubes('タイヤを地面に付ける', cubes, () => fitWheels());
	}

	function editSettings() {
		const before = settingsOf(Project), unit = unitOf(before), wheel = wheelsOf()[0];
		const body = paint(), sub = Texture.all.find(texture => materialOf(texture).slot === SLOT.sub);
		const decimals = value => round(value, 2);
		// 土台のある車では、タイヤの大きさは「土台を調整」で変える。
		const ownTyre = wheel && !measureBase();
		const diameter = wheel && decimals(wheel.radius * 2 * unit), width = wheel && decimals(wheel.width * unit);
		new Dialog({
			id: ID + '_settings',
			title: '車の設定',
			width: 620,
			buttons: ['決定', 'やめる'],
			form: {
				id: { type: 'text', label: '車種 id', value: before.id, placeholder: 'my_car', description: '半角の英小文字・数字・_。公開した後は変えられません' },
				name: { type: 'text', label: '表示名', value: before.name, placeholder: 'マイカー' },
				number: { type: 'number', label: '登録する番号', value: before.number, min: 1, step: 1, description: 'リソースパックの金のシャベルの番号。ほかの乗り物と重ならない番号にします' },
				...(body ? { body: { type: 'color', label: '最初のボディの色', value: hex(mainColor(body)) } } : {}),
				...(sub ? { sub: { type: 'color', label: '最初のサブ塗装の色', value: hex(mainColor(sub)) } } : {}),
				_size: '_',
				scale: { type: 'number', label: '大きさの倍率', value: before.scale, min: 0.1, max: 10, step: 0.1, description: '車全体の大きさ。1.6 なら、Blockbench の 10 が 1 ブロックになります' },
				...(ownTyre ? {
					diameter: { type: 'number', label: 'タイヤ外径（ブロック）', value: diameter, min: 0.1, max: 4, step: 0.05 },
					width: { type: 'number', label: 'タイヤ幅（ブロック）', value: width, min: 0.02, max: 2, step: 0.02 },
				} : {}),
				rider_scale: { type: 'number', label: '乗る人の大きさ', value: before.rider_scale, min: 0.1, max: 2, step: 0.05, description: '1 で元の大きさ。車高の低い車では小さくします' },
				_performance: '_',
				max_speed_kmh: { type: 'number', label: '最高速度（km/h）', value: before.max_speed_kmh, min: 1, max: 400, step: 1 },
				zero_to_100_seconds: { type: 'number', label: '0→100 km/h（秒）', value: before.zero_to_100_seconds, min: 0.05, max: 60, step: 0.05, description: '小さいほど加速が強い。最高速度が 100 km/h に届かない車でも、同じ強さで加速します' },
				turning_radius: { type: 'number', label: '最小回転半径（m）', value: before.turning_radius, min: 1, max: 100, step: 0.1, description: '小さいほど小回りが利く。1 ブロック = 1 m' },
				braking_distance: { type: 'number', label: '制動距離（m）', value: before.braking_distance, min: 1, max: 500, step: 0.1, description: '100 km/h から止まるまでの距離。小さいほどブレーキが強い' },
				durability: { type: 'number', label: '耐久力', value: before.durability, min: 1, step: 1 },
				price: { type: 'number', label: '値段（カーチケット）', value: before.price, min: 0, step: 1 },
			},
			onConfirm(form) {
				const after = { ...before };
				for (const key in DEFAULTS) if (key in form) after[key] = typeof form[key] === 'string' ? form[key].trim() : form[key];
				Project[ID] = after;
				Project.saved = false;

				const wheels = wheelsOf(), seats = seatsOf();
				// 乗る人は、車の大きさとは別に決まるので、倍率を変えたら人形の大きさを合わせ直す。
				const rider = (after.rider_scale / unitOf(after)) / (before.rider_scale / unit);
				const resized = ownTyre && (form.diameter !== diameter || form.width !== width);
				// 倍率を変えると、タイヤも車と一緒に大きくなる。変えていない欄は、その大きさのままにする。
				const size = (value, old) => (value === old ? value / unit : value / unitOf(after));
				const cubes = [...(resized ? wheels.flatMap(each => cubesOf(each.group)) : []), ...(Math.abs(rider - 1) > 1e-6 ? seats.flatMap(seat => seat.cubes) : [])];
				if (cubes.length) editCubes('車の設定を変える', cubes, () => {
					if (resized) fitWheels(size(form.diameter, diameter) / 2, size(form.width, width));
					if (Math.abs(rider - 1) > 1e-6) for (const seat of seats) for (const cube of seat.cubes) resize(cube, seat.at, [rider, rider, rider]);
				});
				for (const [texture, color] of [[body, form.body], [sub, form.sub]]) {
					if (!texture || !color) continue;
					const value = parseInt(tinycolor(color.toHexString ? color.toHexString() : color).toHex(), 16);
					if (value !== mainColor(texture)) repaint(texture, value);
				}
				guides.rebuild();
				refresh();
			},
		}).show();
	}

	function repaint(texture, color) {
		const canvas = recolored(texture, color);
		Undo.initEdit({ textures: [texture], bitmap: true });
		texture.ctx.clearRect(0, 0, texture.width, texture.height);
		texture.ctx.drawImage(canvas, 0, 0);
		texture.updateChangesAfterEdit();
		Undo.finishEdit('塗装の色を変える', { textures: [texture], bitmap: true });
	}

	function applyMaterial(texture) {
		const cubes = Cube.selected.slice();
		if (!cubes.length) return Blockbench.showQuickMessage('先に、素材を変えたい箱を選んでください', 2000);
		Undo.initEdit({ elements: cubes });
		for (const cube of cubes) for (const side of SIDES) if (cube.faces[side].texture !== null) cube.faces[side].texture = texture.uuid;
		Canvas.updateView({ elements: cubes, element_aspects: { faces: true, uv: true } });
		UVEditor.loadData();
		Undo.finishEdit('素材を変える', { elements: cubes });
	}

	/** 選んだ箱を、回るハンドルのグループに入れる。グループがなければ、最初の箱と同じ場所に作る。 */
	function makeSteering() {
		const cubes = Cube.selected.slice();
		if (!cubes.length) return Blockbench.showQuickMessage('先に、ハンドルにしたい箱を選んでください', 2000);
		let group = steeringGroup();
		const created = !group;
		Undo.initEdit({ outliner: true, groups: [], selection: true });
		if (created) {
			group = new Group({ name: STEERING });
			group.isOpen = true;
			group.sortInBefore(cubes[0], 1);
		}
		for (const cube of cubes) if (cube.parent !== group) cube.addTo(group);
		if (created) group.init();
		Undo.finishEdit('ハンドルにする', { outliner: true, groups: created ? [group] : [], selection: true });
		Canvas.updateAll();
		updateSelection();
		refresh();
		Blockbench.showQuickMessage(`「${STEERING}」のグループに入れました。前輪と一緒に回ります`, 3000);
	}

	// --- 画面に出す目安 -------------------------------------------------------------------------

	/** 方眼、プレイヤー、自動で作られる左側。表示だけのもので、選ぶことも書き出すこともない。 */
	const guides = {
		shown: true,
		root: null,
		scenery: null,
		outline: null,
		left: null,
		ghosts: new Map(),
		made: '',

		/** 目安を作り直す。方眼とプレイヤーの大きさは、倍率で変わる。 */
		rebuild() {
			this.dispose();
			if (!isCar()) return;
			this.root = new THREE.Object3D();
			this.root.name = ID + '_guides';
			this.left = new THREE.Object3D();
			this.scenery = new THREE.Object3D();
			this.root.add(this.left, this.scenery);
			const block = 1 / unitOf(settingsOf(Project));
			this.made = `${Project.uuid} ${block}`;
			const size = 8;
			const grid = new THREE.GridHelper(size * block, size, new THREE.LineBasicMaterial({ color: 0xffa726 }));
			grid.position.set(8, 0, 8);
			this.scenery.add(grid);
			// ゲームの中のプレイヤーと同じ、高さ 1.8 ブロックの人。車の右に立たせる。
			const material = new THREE.MeshBasicMaterial({ color: 0x4fc3f7, transparent: true, opacity: 0.45, depthWrite: false });
			const person = new THREE.Object3D();
			for (const [w, h, d, x, y] of [[0.47, 0.47, 0.47, 0, 1.565], [0.47, 0.7, 0.235, 0, 0.98], [0.235, 0.7, 0.235, -0.352, 0.98], [0.235, 0.7, 0.235, 0.352, 0.98], [0.47, 0.63, 0.235, 0, 0.315]]) {
				const part = new THREE.Mesh(new THREE.BoxGeometry(w * block, h * block, d * block), material);
				part.position.set(x * block, y * block, 0);
				person.add(part);
			}
			person.position.set(8 + 1.8 * block, 0, 8);
			this.scenery.add(person);
			// 土台の外周。暗い床が背景に溶け込まないよう、白い線で囲む。大きさは、描くたびに土台に合わせる。
			this.outline = new THREE.LineLoop(
				new THREE.BufferGeometry().setFromPoints([[0, 0], [1, 0], [1, 1], [0, 1]].map(([x, z]) => new THREE.Vector3(x, 0, z))),
				new THREE.LineBasicMaterial({ color: 0xffffff }),
			);
			this.scenery.add(this.outline);
			this.scenery.add(this.label('プレイヤー（1.8 ブロック）', [8 + 1.8 * block, 2.1 * block, 8], block));
			this.scenery.add(this.label('前', [8, 0.15 * block, 8 - 3 * block], block));
			this.scenery.add(this.label('1 マス = 1 ブロック', [8, 0.15 * block, 8 + 3 * block], block));
		},

		label(text, at, block) {
			const canvas = document.createElement('canvas'), context = canvas.getContext('2d'), font = 'bold 48px sans-serif';
			context.font = font;
			canvas.width = Math.ceil(context.measureText(text).width) + 24;
			canvas.height = 64;
			context.font = font;
			context.textBaseline = 'middle';
			context.lineWidth = 8;
			context.strokeStyle = 'rgba(0, 0, 0, 0.8)';
			context.fillStyle = '#ffffff';
			context.strokeText(text, 12, 34);
			context.fillText(text, 12, 34);
			const sprite = new THREE.Sprite(new THREE.SpriteMaterial({ map: new THREE.CanvasTexture(canvas), transparent: true, depthWrite: false }));
			const height = 0.22 * block;
			sprite.scale.set(height * canvas.width / canvas.height, height, 1);
			sprite.position.set(...at);
			return sprite;
		},

		dispose() {
			if (!this.root) return;
			this.root.removeFromParent();
			// 左側の形と材質は、右側の箱と同じものを使っているので、ここでは捨てない。
			this.scenery.traverse(object => {
				object.geometry?.dispose();
				object.material?.map?.dispose();
				object.material?.dispose();
			});
			this.root = null;
			this.ghosts.clear();
			this.made = '';
		},

		/** 描くたびに、左側を右側のいまの形と位置に合わせる。動かしている途中も付いてくる。 */
		sync() {
			const active = isCar();
			const wanted = active && !Modes.display;
			three_grid.visible = !(wanted && this.shown);
			if (!wanted) {
				if (this.root) this.root.visible = false;
				return;
			}
			if (this.made !== `${Project.uuid} ${1 / unitOf(settingsOf(Project))}`) this.rebuild();
			if (this.root.parent !== Project.model_3d) Project.model_3d.add(this.root);
			this.root.visible = true;
			this.scenery.visible = this.shown;
			const floor = chassisGroup()?.children.filter(cube => FLOORS.includes(cube.name)) ?? [];
			this.outline.visible = floor.length > 0;
			if (floor.length) {
				const low = axis => Math.min(...floor.map(cube => cube.from[axis])), high = axis => Math.max(...floor.map(cube => cube.to[axis]));
				this.outline.position.set(low(0), high(1) + 0.05, low(2));
				this.outline.scale.set(high(0) - low(0), 1, high(2) - low(2));
			}
			const seen = new Set();
			const toModel = new THREE.Matrix4().copy(Project.model_3d.matrixWorld).invert();
			// x = 8 を中心に、左右を入れ替える。
			const flip = new THREE.Matrix4().set(-1, 0, 0, 16, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
			for (const node of Outliner.root) {
				eachCube(node, (cube, mirror) => {
					const mesh = cube.mesh;
					if (!mirror || !mesh?.geometry) return;
					seen.add(cube.uuid);
					let ghost = this.ghosts.get(cube.uuid);
					if (!ghost) {
						ghost = new THREE.Mesh(mesh.geometry, mesh.material);
						ghost.matrixAutoUpdate = false;
						this.ghosts.set(cube.uuid, ghost);
						this.left.add(ghost);
					}
					ghost.geometry = mesh.geometry;
					ghost.material = mesh.material;
					ghost.visible = cube.visibility;
					ghost.renderOrder = mesh.renderOrder;
					ghost.matrix.copy(flip).multiply(toModel).multiply(mesh.matrixWorld);
					ghost.matrixWorldNeedsUpdate = true;
				});
			}
			for (const [uuid, ghost] of this.ghosts) {
				if (seen.has(uuid)) continue;
				ghost.removeFromParent();
				this.ghosts.delete(uuid);
			}
		},
	};

	// --- パネル ---------------------------------------------------------------------------------

	let panel;

	function status() {
		if (!isCar()) return { size: null, wheel: '', grounded: true, boxes: 0, materials: [], ready: false, chassis: false, steering: '', poses: '' };
		const settings = settingsOf(Project), unit = unitOf(settings), ignored = { errors: [] };
		const body = bodyNodes().flatMap(node => boxesIn(node, ignored)), wheels = wheelsOf(), size = sizeOf(outerBoxes(body, wheels));
		removeHidden(body);
		const off = wheels.map(wheel => wheel.bottom * unit).find(bottom => Math.abs(bottom) >= 0.01);
		const length = value => round(value * unit, 2).toFixed(2);
		return {
			ready: !!settings.id && !!settings.name,
			chassis: !!measureBase(),
			name: settings.name || '（名前がまだありません）',
			size: size && { width: length(size.width), length: length(size.length), height: length(size.height) },
			grounded: off === undefined,
			wheel: !wheels.length ? 'タイヤがありません' : off === undefined ? `外径 ${length(wheels[0].radius * 2)} ブロック・地面に付いています`
				: `地面${off > 0 ? 'から' : 'に'} ${Math.abs(Math.round(off * 100))} cm ${off > 0 ? '浮いています' : '埋まっています'}`,
			boxes: body.length + (steeringGroup() ? cubesOf(steeringGroup()).length : 0),
			steering: steeringGroup() && cubesOf(steeringGroup()).length ? `箱 ${cubesOf(steeringGroup()).length} 個・前輪と一緒に回ります` : 'ありません（回りません）',
			poses: seatsOf().map(({ name, doll }) => `${name}: ${doll ? '人形の姿勢' : 'ふつうに座る'}`).join('、'),
			materials: Texture.all.map(texture => ({ uuid: texture.uuid, name: nameOf(texture).replace(/^リム\s+[a-z0-9_]+\s+/, 'リム '), source: texture.source })).filter(material => material.name !== '人形'),
		};
	}

	let pending = false;
	/** パネルの表示を直す。続けて何度呼ばれても、1 回にまとめる。 */
	function refresh() {
		if (pending) return;
		pending = true;
		setTimeout(() => {
			pending = false;
			if (panel?.inside_vue) Object.assign(panel.inside_vue.car, status());
		}, 50);
	}

	const STYLE = `
		.m10v { padding: 4px 12px 12px; }
		.m10v h3 { font-size: 1em; margin: 10px 0 4px; }
		.m10v table { width: 100%; }
		.m10v td:first-child { color: var(--color-subtle_text); white-space: nowrap; padding-right: 8px; }
		.m10v .bad { color: var(--color-warning, #ffb347); }
		.m10v .materials { display: grid; grid-template-columns: 1fr 1fr; gap: 3px; }
		.m10v .materials button { display: flex; align-items: center; gap: 6px; min-width: 0; padding: 0 6px; text-align: left; overflow: hidden; white-space: nowrap; }
		.m10v .materials img { width: 18px; height: 18px; image-rendering: pixelated; border: 1px solid var(--color-border); flex: none; }
		.m10v .main { display: flex; flex-direction: column; gap: 4px; margin-top: 10px; }
		.m10v .main button { width: 100%; }
		a.man10_vehicle_pick { color: var(--color-accent); text-decoration: underline; cursor: pointer; }
	`;

	const component = {
		data: () => ({ car: { ready: false, name: '', size: null, wheel: '', grounded: true, boxes: 0, materials: [], chassis: false, steering: '', poses: '' }, guide: true }),
		methods: {
			settings: () => editSettings(),
			base: () => editBase(),
			send: () => exportCar(),
			ground: () => groundWheels(),
			steer: () => makeSteering(),
			pose: () => editPose(),
			apply: material => applyMaterial(Texture.all.find(texture => texture.uuid === material.uuid)),
			toggle() {
				this.guide = guides.shown = !guides.shown;
			},
		},
		template: `
			<div class="m10v">
				<h3>{{ car.name }}</h3>
				<table v-if="car.size">
					<tr><td>全長</td><td>{{ car.size.length }} ブロック</td></tr>
					<tr><td>全幅</td><td>{{ car.size.width }} ブロック</td></tr>
					<tr><td>全高</td><td>{{ car.size.height }} ブロック</td></tr>
					<tr><td>タイヤ</td><td :class="{ bad: !car.grounded }">{{ car.wheel }}</td></tr>
					<tr><td>ハンドル</td><td>{{ car.steering }}</td></tr>
					<tr><td>乗る姿勢</td><td>{{ car.poses }}</td></tr>
					<tr><td>車体のポリゴン</td><td :class="{ bad: car.boxes > ${MAX_BOXES} }">{{ car.boxes }} 個（目安は ${MAX_BOXES} 個まで）</td></tr>
				</table>
				<h3>選んだ箱の素材を変える</h3>
				<div class="materials">
					<button v-for="material in car.materials" :key="material.uuid" :title="material.name" @click="apply(material)"><img :src="material.source">{{ material.name }}</button>
				</div>
				<div class="main">
					<button v-if="!car.grounded" @click="ground">タイヤを地面に付ける</button>
					<button v-if="car.chassis" @click="base">土台を調整</button>
					<button @click="steer" title="選んだ箱を「ハンドル」のグループに入れます。このグループの箱が、前輪と一緒に回ります">選んだ箱をハンドルにする</button>
					<button @click="pose" title="前傾や立ち乗りなど、乗る人の姿勢を決めます">乗る姿勢</button>
					<button @click="toggle">{{ guide ? '目安を隠す' : '目安を表示する' }}</button>
					<button @click="settings">車の設定</button>
					<button @click="send">書き出し</button>
				</div>
			</div>`,
	};

	/** Blockbench の「テクスチャ名に使えない文字」の警告を、車では出さない。書き出すときに、使える名前へ直しているため。 */
	function silenceTextureNames() {
		const check = Validator.checks.find(each => each.id === 'texture_names');
		if (!check) return;
		const before = check.condition;
		check.condition = context => !isCar() && Condition(before, context);
		disposables.push({ delete: () => { check.condition = before; } });
	}

	// --- 登録 -----------------------------------------------------------------------------------

	const disposables = [];
	const REFRESH_ON = ['finish_edit', 'finished_edit', 'undo', 'redo', 'select_project', 'load_project', 'update_selection', 'close_project'];
	const onFrame = () => guides.sync();
	/** 足したばかりの箱には塗装を付け、土台があれば床の上に置く。Blockbench は、車の外の隅に置いてしまう。 */
	const onAddCube = ({ object }) => {
		const texture = paint();
		if (!isCar() || !texture) return;
		for (const side of SIDES) if (object.faces[side].texture === false) object.faces[side].texture = texture.uuid;
		const base = measureBase();
		if (base) {
			const unit = unitOf(settingsOf(Project)), size = object.to.map((value, axis) => value - object.from[axis]);
			let mirror = false;
			for (let group = object.parent; group instanceof Group; group = group.parent) mirror ||= isMirrored(group);
			// 左右に付ける箱は、全幅の右端に合わせる。
			const from = [mirror ? 8 + base.width / unit / 2 - size[0] : 8 - size[0] / 2, base.floor / unit + FLOOR_THICKNESS, 8 - size[2] / 2].map(value => round(value));
			object.from.V3_set(from);
			object.to.V3_set(from.map((value, axis) => round(value + size[axis])));
			object.origin.V3_set(from.map((value, axis) => round(value + size[axis] / 2)));
		}
		Canvas.updateView({ elements: [object], element_aspects: { transform: true, geometry: true, faces: true, uv: true } });
		updateSelection();
	};

	/** テンプレートを開いたら、名前のない新しい車として扱う。そのまま保存しても、テンプレートを上書きしない。 */
	const onLoadProject = ({ path }) => {
		if (!/(^|[\\/])(car|chassis)_template\.bbmodel$/.test(path || '')) return;
		const project = Project;
		setTimeout(() => {
			project.save_path = '';
			project.name = '新しい車';
		}, 0);
	};

	/**
	 * プラグインより先に開かれていた車の設定を、保存してあるファイルから読み直す。
	 *
	 * Blockbench は、起動時にプラグインの読み込みが長引くと、それを待たずにモデルを開く（ファイルを指定して起動したとき）。
	 * そのとき開かれたモデルは、まだプラグインが設定の置き場所を登録していないので、ファイルの中の設定を読み捨てている。
	 * そのままにすると、設定が初期値に戻り、保存したときにファイルからも消える。
	 */
	function recoverSettings() {
		for (const project of ModelProject.all) {
			if (project.format?.id !== 'java_block' || !project.save_path || Object.keys(project[ID] || {}).length) continue;
			Blockbench.read([project.save_path], { readtype: 'text', errorbox: false }, files => {
				let saved;
				try {
					saved = JSON.parse(files[0].content)[ID];
				} catch {
					// 圧縮して保存したファイルなどは読めない。設定は、初期値のままになる。
					return;
				}
				if (!saved || typeof saved !== 'object' || Object.keys(project[ID] || {}).length) return;
				project[ID] = saved;
				refresh();
			});
		}
	}

	Plugin.register(ID, {
		title: 'Man10Vehicle',
		author: 'Man10',
		description: 'Man10Vehicle の車を作り、リソースパックと車種のファイルを書き出します。',
		icon: 'directions_car',
		version: '1.0.0',
		min_version: '5.0.0',
		variant: 'desktop',
		// テンプレートに入っている車の設定を読めるよう、ファイルを開く前に読み込んでおく。
		await_loading: true,
		onload() {
			// 条件は、そのモデル自身の形式で決める。{ formats } と書くと、いま画面に出ているモデルの形式で決まってしまう。
			disposables.push(new Property(ModelProject, 'object', ID, { default: {}, exposed: false, condition: project => project?.format?.id === 'java_block' }));
			recoverSettings();
			disposables.push(Blockbench.addCSS(STYLE));
			const actions = [
				new Action(ID + '_settings', { name: '車の設定', icon: 'tune', condition: isCar, click: editSettings }),
				new Action(ID + '_base', { name: '土台を調整', icon: 'straighten', condition: () => isCar() && !!measureBase(), click: editBase }),
				new Action(ID + '_pose', { name: '乗る姿勢', icon: 'airline_seat_recline_normal', condition: isCar, click: editPose }),
				new Action(ID + '_export', { name: '車を書き出す', icon: 'directions_car', condition: isCar, click: exportCar }),
			];
			for (const action of actions) MenuBar.addAction(action, 'tools');
			disposables.push(...actions);
			panel = new Panel(ID, {
				name: 'Man10Vehicle',
				icon: 'directions_car',
				condition: () => isCar() && !Modes.display,
				default_position: { slot: 'left_bar', float_position: [0, 0], float_size: [320, 520], height: 520 },
				component,
			});
			disposables.push(panel);
			silenceTextureNames();
			for (const event of REFRESH_ON) Blockbench.on(event, refresh);
			Blockbench.on('add_cube', onAddCube);
			Blockbench.on('load_project', onLoadProject);
			Blockbench.on('render_frame', onFrame);
			refresh();
		},
		onunload() {
			for (const event of REFRESH_ON) Blockbench.removeListener(event, refresh);
			Blockbench.removeListener('add_cube', onAddCube);
			Blockbench.removeListener('load_project', onLoadProject);
			Blockbench.removeListener('render_frame', onFrame);
			guides.dispose();
			three_grid.visible = true;
			for (const each of disposables.splice(0)) each.delete();
			panel = undefined;
		},
	});
})();
