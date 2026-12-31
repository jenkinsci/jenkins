import behaviorShim from "@/util/behavior-shim";
import { initItemList } from "@/pages/dashboard/item-list";
import { initRecent } from "@/pages/dashboard/recent";
import { initPinViews, initViewTypes } from "@/pages/dashboard/pin-views";
import { initTabs } from "@/pages/dashboard/tabs";

const applySubtree = (element) => behaviorShim.applySubtree(element, true);

behaviorShim.specify(".app-dashboard-items", "dashboard-items", 1000, (root) =>
  initItemList(root, { applySubtree }),
);

// Before the tooltip behaviour, which adds attributes to the rows, so that the rows
// are recorded as the server rendered them
behaviorShim.specify("#dashboard-recent", "dashboard-recent", 999, (root) =>
  initRecent(root, { applySubtree }),
);

behaviorShim.specify(
  "#dashboard-pin-views",
  "dashboard-pin-views",
  1000,
  (button) => initPinViews(button),
);

behaviorShim.specify(
  ".app-dashboard-pin-views__create",
  "dashboard-new-view",
  1000,
  (form) => initViewTypes(form),
);

behaviorShim.specify(".app-dashboard-tabs", "dashboard-tabs", 1000, (tabs) =>
  initTabs(tabs),
);
