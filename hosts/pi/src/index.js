/**
 * AgentLAN Pi host public API.
 */

export { PiHost, createPiHost } from './pi-host.js';
export { PiSession, composePromptText, snapshotItem, advanceStreamText } from './pi-session.js';
export { PiRpcClient, PiRpcError } from './pi-rpc.js';
export {
  SessionCatalog,
  appendSessionEntry,
  defaultSessionDir,
  parseSessionFile,
  readJsonlRecords,
  activeBranchEntries,
} from './session-catalog.js';
export {
  applyModelThinking,
  buildModelCatalog,
  buildThinkingCatalog,
  catalogFromOptions,
  finalizePiCatalog,
  probePiCatalog,
  resolvePiBinary,
  unionModelThinking,
} from './pi-catalog.js';
export {
  renderPairingPage,
  renderDesktopPage,
  handleDesktopPage,
  sendHtml,
  sendAsset,
  escapeHtml,
} from './desktop-page.js';
export { encodeQr, renderQrSvg, QR_MAX_BYTES } from './qr.js';
export {
  PI_HOST_COMMANDS,
  buildPiAutocompleteCandidates,
  filterPiAutocompleteCandidates,
  piAutocompleteResult,
  piAutocompleteSourceTag,
  probePiCommands,
} from './autocomplete.js';
export { DesktopClient, createInitialDesktopState, DESKTOP_ENDPOINTS } from '../web/client.js';
export {
  mapExtensionUiRequest,
  routeInteractionAnswer,
  cancelInteractionRecord,
  normalizeAssistantMessage,
  normalizeUserMessage,
  imageAttachments,
  contentToText,
  toolResultText,
  toolOutputText,
  parseToolArguments,
  piModelId,
  thinkingLabel,
} from './normalize.js';
