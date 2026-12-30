// A rehearsal's requests and WebSockets, each on a connection of its own: the Worker is replaced
// between them.
import { request as http } from "node:http";
import { request as https } from "node:https";

const PATIENCE_MS = 30_000;
const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function once(method, url, { headers = {}, text = "" }) {
  return new Promise((resolve, reject) => {
    const sent = (url.startsWith("https") ? https : http)(url, { method, agent: false, headers, timeout: PATIENCE_MS });
    sent.on("timeout", () => sent.destroy(new Error(`${method} ${new URL(url).pathname}: no answer`)));
    sent.on("error", reject);
    sent.on("response", (response) => {
      let answer = "";
      response.setEncoding("utf8").on("data", (piece) => (answer += piece)).on("error", reject);
      response.on("end", () => resolve({ status: response.statusCode, text: answer, headers: response.headers }));
    });
    sent.end(text);
  });
}

/** Asks again when there was no connection; and after a lost answer only where asking changes nothing. */
export async function send(method, url, options = {}) {
  for (let attempt = 1; ; attempt++) {
    try {
      return await once(method, url, options);
    } catch (error) {
      const unsent = ["ENOTFOUND", "EAI_AGAIN", "ECONNREFUSED"].includes(error.code);
      if (attempt === 3 || !(unsent || method === "GET")) throw error;
      await pause(attempt * 2000);
    }
  }
}

/** An open WebSocket that keeps what it hears; `next` and `closed` give null when they waited in vain. */
export async function listen(url, { headers = {}, protocols = [] } = {}) {
  const socket = new WebSocket(url, { headers, protocols });
  const heard = [];
  let ended = null;
  socket.addEventListener("message", ({ data }) => heard.push(JSON.parse(data)));
  socket.addEventListener("close", ({ code }) => (ended = code));
  socket.addEventListener("error", () => {});
  const until = async (found) => {
    for (const from = Date.now(); Date.now() - from < PATIENCE_MS / 2; await pause(50)) {
      const what = found();
      if (what !== null) return what;
    }
    return null;
  };
  if ((await until(() => (socket.readyState === WebSocket.OPEN || ended !== null ? true : null))) === null || ended !== null) {
    throw new Error(`${new URL(url).pathname}: the WebSocket does not open`);
  }
  return {
    next: (type) => until(() => (heard.some((message) => message.type === type) ? heard.splice(heard.findIndex((message) => message.type === type), 1)[0] : null)),
    closed: () => until(() => ended),
    say: (message) => socket.send(JSON.stringify(message)),
    end: () => socket.close(),
  };
}
