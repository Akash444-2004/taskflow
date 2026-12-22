import { api, apiErrorMessage } from "./api";

/**
 * Sends a turn (or an approved action) to the TaskFlow Copilot API.
 * The shared axios instance attaches the TaskFlow access token and refreshes
 * it on 401, so the assistant always acts with the signed-in user's session.
 */
export async function sendAssistantMessage({ messages, confirm }) {
  try {
    const { data } = await api.post("/assistant/chat", {
      messages,
      ...(confirm ? { confirm } : {})
    });
    return data;
  } catch (error) {
    throw new Error(apiErrorMessage(error));
  }
}
