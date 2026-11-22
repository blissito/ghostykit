// Las opciones para responder con un clic, como pieza suelta: la usa la burbuja de Piloto (bloque
// ```ask-user``` o la lista implícita del final) y cualquier otra pantalla que ya tenga su lista
// (p. ej. la pregunta de un agente de desarrollo). No necesita <Piloto>: fuera de él toma los textos
// por defecto y las clases que le pase la app.
import { ArrowUpRight } from "lucide-react";
import { usePiloto } from "./context";

export type ReplyChoicesProps = {
  /** Las opciones; cada una se pinta y se manda TAL CUAL. */
  options: string[];
  /** El clic: recibe el texto de la opción. */
  onChoose: (text: string) => void;
  /** Pregunta sobre la lista (la del bloque ask-user). Vacía u omitida: no se pinta. */
  question?: string;
  /** Antepone «1.», «2.»… a cada opción. */
  numbered?: boolean;
  /** Apaga los botones (p. ej. mientras el agente sigue trabajando o ya se contestó). */
  disabled?: boolean;
  /** Clases de la lista (`<ul>`); reemplazan las de por defecto. */
  className?: string;
  /** Clases de cada botón; reemplazan las de por defecto (para pintarlo con los tokens de tu app). */
  buttonClassName?: string;
  /** Clases de la pregunta; reemplazan las de por defecto. */
  questionClassName?: string;
  /** Etiqueta accesible de la lista; por defecto la de los textos de Piloto. */
  ariaLabel?: string;
};

const LIST = "mt-3 flex flex-col gap-2";
const BUTTON =
  "group flex w-full cursor-pointer items-center gap-3 rounded-xl border border-border-primary bg-background-primary px-4 py-2.5 text-left font-sans text-sm text-text-primary transition-colors hover:border-brand-300 hover:bg-background-secondary focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-600 disabled:cursor-default disabled:opacity-50";
const QUESTION = "mt-3 font-sans text-sm font-medium text-text-primary";

export function ReplyChoices({ options, onChoose, question, numbered = false, disabled = false, className, buttonClassName, questionClassName, ariaLabel }: ReplyChoicesProps) {
  const { strings: t } = usePiloto();
  if (!options.length) return null;
  return (
    <>
      {question ? <p className={questionClassName ?? QUESTION}>{question}</p> : null}
      <ul className={className ?? LIST} aria-label={ariaLabel ?? t.replyOptions}>
        {options.map((option, i) => (
          <li key={i} style={{ animation: "gs-tramo 400ms linear both" }}>
            <button type="button" disabled={disabled} onClick={() => onChoose(option)} className={buttonClassName ?? BUTTON}>
              {numbered && <span className="shrink-0 tabular-nums text-text-tertiary">{i + 1}.</span>}
              <span className="min-w-0 flex-1">{option}</span>
              <ArrowUpRight className="h-4 w-4 shrink-0 text-text-tertiary transition-colors group-hover:text-text-primary" />
            </button>
          </li>
        ))}
      </ul>
    </>
  );
}
