import { api, apiErrorMessage } from "./api";

/**
 * Ben's conversation API. The shared axios instance attaches the TaskFlow
 * access token and refreshes it on 401, so every request runs as the signed-in
 * user. Conversations and approvals are stored on the server per user, which
 * keeps chat history and pending proposals across navigation and refresh.
 */

async function request(promise) {
  try {
    const { data } = await promise;
    return data;
  } catch (error) {
    throw new Error(apiErrorMessage(error));
  }
}

export function listConversations() {
  return request(api.get("/assistant/conversations"));
}

export function createConversation(title) {
  return request(
    api.post("/assistant/conversations", title ? { title } : {})
  );
}

export function getConversation(conversationId) {
  return request(api.get(`/assistant/conversations/${conversationId}`));
}

export function deleteConversation(conversationId) {
  return request(api.delete(`/assistant/conversations/${conversationId}`));
}

export function sendConversationMessage(conversationId, content) {
  return request(
    api.post(`/assistant/conversations/${conversationId}/messages`, { content })
  );
}

export function confirmConversationAction(conversationId, actionId) {
  return request(
    api.post(
      `/assistant/conversations/${conversationId}/actions/${actionId}/confirm`
    )
  );
}

export function cancelConversationAction(conversationId, actionId) {
  return request(
    api.post(
      `/assistant/conversations/${conversationId}/actions/${actionId}/cancel`
    )
  );
}

/**
 * Legacy stateless chat helper, kept for backwards compatibility with older
 * clients and tests. New UI code uses the conversation functions above.
 */
export async function sendAssistantMessage({ messages, confirm }) {
  return request(
    api.post("/assistant/chat", {
      messages,
      ...(confirm ? { confirm } : {})
    })
  );
}
