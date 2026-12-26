// El agente propone y recomienda; la persona sólo toca. Una pregunta a la vez, con sus opciones en grande. Sale sola del
// bloque ```ask-user``` cuando trae `best` o `details`, y sirve suelta, fuera de <Piloto>. Los dibujos van siempre en
// <img>: ahí un SVG no corre código.
import { useEffect, useRef, useState } from "react";
import { answerPicks, type PickQuestion } from "../core/options";
import { usePiloto } from "./context";

export type PicksProps = {
  questions: PickQuestion[];
  /** El texto con lo escogido, listo para mandarse. */
  onChoose: (text: string, chosen: number[]) => void;
  /** «Prefiero escribir» (p. ej. enfocar la caja). Sin él, no se pinta. */
  onWrite?: () => void;
  disabled?: boolean;
  className?: string;
};

/** Lo que se ve la escogida antes de pasar a la siguiente. */
const SETTLE_MS = 520;

export function Picks({ questions, onChoose, onWrite, disabled = false, className }: PicksProps) {
  const { strings: t } = usePiloto();
  const [chosen, setChosen] = useState<number[]>([]);
  const [taken, setTaken] = useState<number | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => () => void (timer.current && clearTimeout(timer.current)), []);
  const at = Math.min(chosen.length, questions.length - 1);
  // Con teclado, el foco pasa a la pregunta nueva en vez de perderse con la anterior.
  const moved = useRef(false);
  useEffect(() => {
    if (moved.current) root.current?.querySelector<HTMLButtonElement>(".gk-pick")?.focus({ preventScroll: true });
    moved.current = false;
  }, [at]);
  const q = questions[at];
  if (!q) return null;
  const off = disabled || taken !== null;

  const choose = (i: number, keyboard: boolean) => {
    if (off) return;
    setTaken(i);
    timer.current = setTimeout(() => {
      const all = [...chosen, i];
      setTaken(null);
      if (all.length < questions.length) {
        moved.current = keyboard;
        setChosen(all);
      } else onChoose(answerPicks(questions, all), all);
    }, SETTLE_MS);
  };
  // «Decide tú»: lo ya escogido se respeta y el resto va con lo que recomienda.
  const forMe = questions.slice(at).every((x) => x.best !== undefined);
  const decide = () => {
    if (off) return;
    const all = [...chosen, ...questions.slice(at).map((x) => x.best!)];
    onChoose(answerPicks(questions, all), all);
  };

  return (
    <div ref={root} className={`gk-picks ${className ?? ""}`} role="group" aria-label={q.question || t.replyOptions}>
      {(q.question || questions.length > 1) && (
        <div className="gk-picks-head">
          {q.question && <p key={at} className="gk-picks-ask" aria-live="polite">{q.question}</p>}
          {questions.length > 1 && (
            <span className="gk-picks-dots" role="img" aria-label={t.pickStep(at + 1, questions.length)}>
              {questions.map((_, i) => <i key={i} data-on={i <= at || undefined} />)}
            </span>
          )}
        </div>
      )}
      <div className="gk-picks-row" key={at}>
        {q.options.map((option, i) => {
          const d = q.details?.[i];
          return (
            <button key={i} type="button" className="gk-pick" style={{ "--i": i } as React.CSSProperties} disabled={off} data-best={q.best === i || undefined} data-state={taken === null ? undefined : taken === i ? "taken" : "left"} onClick={(e) => choose(i, e.detail === 0)}>
              {d?.image && <img src={d.image} alt="" draggable={false} />}
              <span className="gk-pick-text">
                {q.best === i && <em>{t.pickBest}</em>}
                <strong>{option}</strong>
                {d?.line && <span>{d.line}</span>}
              </span>
            </button>
          );
        })}
      </div>
      {(forMe || onWrite) && (
        <div className="gk-picks-more">
          {forMe && <button type="button" disabled={off} onClick={decide}>{t.pickForMe}</button>}
          {onWrite && <button type="button" disabled={off} onClick={onWrite}>{t.pickWrite}</button>}
        </div>
      )}
    </div>
  );
}
