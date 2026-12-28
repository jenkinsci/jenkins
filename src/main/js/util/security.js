function xmlEscape(str) {
  return str.replace(/[<>&'"]/g, (match) => {
    switch (match) {
      case "<":
        return "&lt;";
      case ">":
        return "&gt;";
      case "&":
        return "&amp;";
      case "'":
        return "&apos;";
      case '"':
        return "&quot;";
    }
  });
}

/** Escapes a value for use in HTML; missing values become empty. */
function escapeHtml(value) {
  return value === undefined || value === null ? "" : xmlEscape(String(value));
}

export { escapeHtml, xmlEscape };
