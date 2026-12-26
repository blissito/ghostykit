// ghostykit/core — el estado del chat sin React: tipos, reductor puro sobre eventos AG-UI y parsers.
export * from "./types";
export {
  argsDetail,
  beginSend,
  beginSteer,
  createPilotState,
  dropLastExchange,
  expiryMs,
  lastUserTurn,
  markSubagent,
  messagesToTurns,
  prependHistory,
  queueMessage,
  reduceAgUiEvent,
  resolvePermission,
  sendFailed,
  stopTurn,
  subagentsOf,
  takeQueued,
  unqueue,
  toPermission,
} from "./reducer";
export { formatHumanDate, humanizeDates, type HumanDateOptions } from "./dates";
export { createKeep, type Keep, type KeepStore, type PendingMessage } from "./keep";
export { applyJsonPatch, type PatchOp } from "./jsonPatch";
export { extractBlocks, isNarration, narrationToMarkdown, splitNarration, type TextBlock } from "./narration";
export {
  ASK_USER_MAX_OPTIONS,
  PICKS_MAX_OPTIONS,
  PICKS_MAX_QUESTIONS,
  answerPicks,
  cleanReplyOption,
  extractAskUser,
  extractReplyOptions,
  resolveReplyOptions,
  stripAskUser,
  type AskUser,
  type PickDetail,
  type PickQuestion,
  type ReplyOptions,
  type ResolvedReplyOptions,
} from "./options";
export {
  TOOL_VERBS_EN,
  TOOL_VERBS_ES,
  groupSteps,
  isRunning,
  stepLabel,
  summarizeTools,
  toolName,
  toolNames,
  type ToolVerb,
  type ToolVerbs,
} from "./steps";
export { applyReferences, cleanUserText, formatDuration, systemNoteOf } from "./text";
