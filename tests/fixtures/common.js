// Each page reports what really happened to the test server, so pass/fail never relies on what the agent claims.
function report(event, data) {
  return fetch('/event', {method: 'POST', body: JSON.stringify({event, ...data})});
}
function formData(form) { return Object.fromEntries(new FormData(form).entries()); }
