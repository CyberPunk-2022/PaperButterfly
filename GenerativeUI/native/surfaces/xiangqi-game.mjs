import { Chess, DEFAULT_POSITION, validateFen } from "@weshell/xiangqi.js";

export const startFen = DEFAULT_POSITION;
// ICCS coordinates are shared by the lesson prompt, on-board hints and the rules tests.
export const lessons = [
  { name: "双车错", fen: "9/9/4k4/1R7/R8/9/9/9/9/5K3 w - - 0 1", line: ["a5a7", "e7e8", "b6b8", "e8e9", "a7a9"] },
  { name: "困毙", fen: "4k4/R4R3/9/9/9/9/9/9/9/5K3 w - - 0 1", line: ["a8d8"] },
];
export const pieceNames = {
  w: { k: "帅", a: "仕", b: "相", n: "马", r: "车", c: "炮", p: "兵" },
  b: { k: "将", a: "士", b: "象", n: "马", r: "车", c: "炮", p: "卒" },
};

export function readScore(fen, moves) {
  const input = (fen ?? startFen).trim().replace(/ r(?= |$)/, " w");
  const lesson = lessons.find((entry) => entry.name === input || entry.fen === input);
  const initial = lesson?.fen ?? input;
  const steps = [];
  const validation = validateFen(initial);
  if (!validation.ok) {
    const reasons = {
      "Invalid FEN: missing red king": "原局缺少红帅。",
      "Invalid FEN: missing black king": "原局缺少黑将。",
      "Invalid FEN: kings are facing each other (flying general)": "原局将帅照面，中间没有棋子。",
    };
    return { steps, error: reasons[validation.error] ?? "起始局面无效，请核对中国象棋 FEN。" };
  }
  const game = new Chess(initial);
  const red = game.findPiece({ color: "w", type: "k" })[0];
  const black = game.findPiece({ color: "b", type: "k" })[0];
  if (!/^[def][012]$/.test(red) || !/^[def][789]$/.test(black)) {
    return { steps, error: "起始局面无效，将和帅都须位于各自的九宫。" };
  }
  if (game.isAttacked(game.turn() === "w" ? black : red, game.turn())) {
    return { steps, error: "起始局面的行棋方有误，请检查被将军的一方。" };
  }
  for (const entry of moves) {
    try {
      const move = game.move(entry.normalize("NFKC").trim());
      if (move.from === move.to) throw new Error("象棋不能停着");
      steps.push({
        label: move.zh,
        iccs: move.from + move.to,
        to: move.to,
        fen: move.after,
      });
    } catch {
      return {
        initial,
        lesson,
        steps,
        error: "第 " + (steps.length + 1) + " 着「" + entry + "」不合法。",
      };
    }
  }
  return { initial, lesson, steps };
}

export function positionAt(score, ply) {
  if (!score.initial) throw new Error("需要合法的起始局面");
  const game = new Chess(ply ? score.steps[ply - 1].fen : score.initial);
  const check = game.isCheck();
  const color = game.turn() === "w" ? "红方" : "黑方";
  const moves = game.moves();
  const status = moves.length
    ? color + (check ? "被将军" : "行棋")
    : color +
      (check ? "被将死" : "困毙") +
      "，" +
      (game.turn() === "w" ? "黑方" : "红方") +
      "胜";
  return { game, moves, status, stalemate: !moves.length && !check };
}
