import { useContext, useMemo, useState } from "react";
import { Field } from "./bridge";
import { lessons, pieceNames, positionAt, readScore } from "./xiangqi-game.mjs";
import "./xiangqi.css";

const files = [..."abcdefghi"];
const numbers = "九八七六五四三二一";
const ranks = [9, 8, 7, 6, 5, 4, 3, 2, 1, 0];
const columns = files.map((_, i) => 50 + i * 100);

function BoardLines() {
  return (
    <svg className="xq-lines" viewBox="0 0 900 1000" aria-hidden="true">
      <g fill="none" stroke="currentColor" strokeWidth="2.8">
        <rect x="39" y="39" width="822" height="922" rx="3" strokeWidth="4" />
        {ranks.map((i) => (
          <path key={i} d={"M50 " + (50 + i * 100) + " h800"} />
        ))}
        {columns.map((x, i) => (
          <path
            key={x}
            d={
              i === 0 || i === 8
                ? "M" + x + " 50v900"
                : "M" + x + " 50v400m0 100v400"
            }
          />
        ))}
        <path d="M350 50l200 200m-200 0l200 -200M350 750l200 200m-200 0l200 -200" />
      </g>
      <g className="xq-river" textAnchor="middle">
        <text x="246" y="518">
          楚 河
        </text>
        <text x="654" y="518">
          汉 界
        </text>
      </g>
    </svg>
  );
}

function Board({ score, moves, mode = "free", side = "red", field }) {
  const [review, setReview] = useState(null);
  const [selected, select] = useState(null);
  const count = score.steps.length;
  const ply = Math.min(review ?? count, count);
  const reviewing = ply < count;
  const {
    game,
    moves: legal,
    status,
    stalemate,
  } = useMemo(() => positionAt(score, ply), [score, ply]);
  const example = useMemo(() => score.lesson && readScore(score.lesson.fen, score.lesson.line), [score.lesson]);
  const followsExample = example && score.steps.slice(0, ply).every((step, i) => step.iccs === example.steps[i]?.iccs);
  const hint = followsExample && example.steps[ply];
  const current = score.steps[ply - 1];
  const origin = selected?.fen === game.fen() ? selected.square : null;
  const targets = legal
    .filter((move) => origin && move.startsWith(origin))
    .map((move) => move.slice(2));
  const editing =
    field.enabled &&
    mode === "free" &&
    !reviewing &&
    !score.error &&
    moves.length < 128 &&
    legal.length > 0;
  const black = side === "black";
  const orderedFiles = black ? [...files].reverse() : files;
  const displayRanks = black ? [...ranks].reverse() : ranks;

  function tap(square) {
    if (!editing) return;
    if (targets.includes(square)) {
      field.change([...moves, origin + square]);
      select(null);
    } else {
      const piece = game.get(square);
      select(
        square !== origin && piece?.color === game.turn()
          ? { square, fen: game.fen() }
          : null,
      );
    }
  }
  function show(index) {
    setReview(index === count ? null : index);
    select(null);
  }
  return (
    <div className="xq">
      <div className="xq-status" aria-live="polite">
        <span
          className={"xq-side " + (game.turn() === "w" ? "red" : "black")}
        />
        {status}
        {reviewing && <span className="xq-muted">第 {ply} 着</span>}
      </div>
      {score.lesson && (
        <div className="xq-lesson">
          <strong>{score.lesson.name}练习</strong>
          {hint && <span>示范下一着：{hint.label}（{hint.iccs.slice(0, 2)} → {hint.to}）</span>}
          {!followsExample && legal.length > 0 && <span>已走入变化，可悔棋回到示范着法。</span>}
        </div>
      )}
      <div
        className="xq-board"
        role="group"
        aria-label="中国象棋棋盘"
        data-ply={ply}
      >
        <BoardLines />
        <div className="xq-intersections">
          {displayRanks.flatMap((rank) =>
            orderedFiles.map((file) => {
              const square = file + rank,
                piece = game.get(square);
              const glyph = piece && pieceNames[piece.color][piece.type];
              const target = targets.includes(square);
              return (
                <button
                  key={square}
                  type="button"
                  data-square={square}
                  data-piece={glyph}
                  className={
                    "xq-point" +
                    (target ? " target" : "") +
                    (origin === square ? " selected" : "") +
                    (current?.to === square ? " latest" : "")
                  }
                  aria-label={
                    square +
                    " " +
                    (piece
                      ? (piece.color === "w" ? "红" : "黑") + glyph
                      : "空位") +
                    (target ? " 可走" : "")
                  }
                  aria-pressed={origin === square}
                  aria-disabled={!editing}
                  onClick={() => tap(square)}
                >
                  {piece && (
                    <span
                      className={
                        "xq-piece " + (piece.color === "w" ? "red" : "black")
                      }
                    >
                      {glyph}
                    </span>
                  )}
                </button>
              );
            }),
          )}
        </div>
      </div>
      <div className="xq-files" aria-hidden="true">
        {orderedFiles.map((file) => (
          <span key={file}>
            {black ? files.indexOf(file) + 1 : numbers[files.indexOf(file)]}
          </span>
        ))}
      </div>
      {stalemate && (
        <p className="xq-muted">
          行棋方未被将军，但全军已无合法着法，按困毙判负。
        </p>
      )}
      {score.error && <p role="alert">{score.error}</p>}
      {moves.length === 128 && mode === "free" && (
        <p>本张棋盘已记录 128 着。</p>
      )}
      <div className="xq-tools">
        <button disabled={ply === 0} onClick={() => show(ply - 1)}>
          上一着
        </button>
        <button disabled={!reviewing} onClick={() => show(ply + 1)}>
          下一着
        </button>
        {reviewing && <button onClick={() => show(count)}>回到当前</button>}
        {mode === "free" && !reviewing && (
          <button
            disabled={!moves.length || !field.enabled}
            onClick={() => {
              select(null);
              field.change(moves.slice(0, -1));
            }}
          >
            悔棋
          </button>
        )}
      </div>
      <div className="xq-score" aria-label="棋谱">
        {count === 0 ? (
          <span className="xq-muted">
            {mode === "free" ? "点击己方棋子，再点标出的落点" : "初始局面"}
          </span>
        ) : (
          score.steps.map((step, i) => (
            <button
              key={i}
              aria-current={i + 1 === ply ? "step" : undefined}
              onClick={() => show(i + 1)}
            >
              <small>{i + 1}</small>
              {step.label}
            </button>
          ))
        )}
      </div>
    </div>
  );
}

function ReplacementPractice({ error, enabled }) {
  const [lesson, choose] = useState(null);
  const [moves, setMoves] = useState([]);
  const score = useMemo(() => lesson && readScore(lesson.fen, moves), [lesson, moves]);
  return (
    <div className="xq">
      <p role="alert">{error} 可另开已验证的练习，着法以新棋盘为准。</p>
      <div className="xq-tools">
        {lessons.map((entry) => (
          <button key={entry.name} disabled={!enabled || entry === lesson}
            onClick={() => { choose(entry); setMoves([]); }}>
            {entry.name}练习
          </button>
        ))}
      </div>
      {score && <Board key={lesson.name} score={score} moves={moves} field={{ enabled, change: setMoves }} />}
    </div>
  );
}

export function XiangqiBoard({ props }) {
  const field = useContext(Field);
  // Native sends fresh objects after a resize or a theme change. Replay only when chess data changes.
  const key = JSON.stringify(props.moves);
  const score = useMemo(
    () => readScore(props.fen, JSON.parse(key)),
    [props.fen, key],
  );
  if (!score.initial) return <ReplacementPractice key={props.fen} error={score.error} enabled={field.enabled} />;
  return <Board key={props.fen ?? ""} score={score} {...props} field={field} />;
}
