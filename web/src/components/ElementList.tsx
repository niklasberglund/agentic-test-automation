import { InlineEdit } from "./InlineEdit";
import type { Element, LocatorStrategy } from "../api/types";

interface Props {
  elements: Element[];
  activeId: string | null;
  onActiveChange: (id: string | null) => void;
  onRename: (id: string, slug: string) => Promise<unknown>;
  onDescribe: (id: string, description: string) => Promise<unknown>;
}

const STRATEGY_LABEL: Record<LocatorStrategy, string> = {
  ACCESSIBILITY_ID: "accessibility-id",
  RESOURCE_ID: "resource-id",
  UIAUTOMATOR: "uiautomator",
  XPATH: "xpath",
  CLASS_NAME: "class-name",
};

export function ElementList({ elements, activeId, onActiveChange, onRename, onDescribe }: Props) {
  if (elements.length === 0) {
    return <p className="hint">This view has no elements yet.</p>;
  }

  return (
    <div>
      {elements.map((element) => (
        <div
          key={element.id}
          className={`element${activeId === element.id ? " element--active" : ""}`}
          onMouseEnter={() => onActiveChange(element.id)}
          onMouseLeave={() => onActiveChange(null)}
        >
          <div className="element__head">
            <span className="element__kind">{element.kind}</span>
            <InlineEdit
              value={element.slug}
              placeholder="name this element"
              ariaLabel={`Element slug for ${element.slug || element.id}`}
              onSave={(slug) => onRename(element.id, slug)}
            />
          </div>

          <InlineEdit
            value={element.description}
            placeholder="what is it for?"
            ariaLabel={`Element description for ${element.slug || element.id}`}
            onSave={(description) => onDescribe(element.id, description)}
          />

          <ul className="locators">
            {[...(element.locators ?? [])]
              .sort((a, b) => a.priority - b.priority)
              .map((locator) => {
                const wins = locator.successCount ?? 0;
                const attempts = wins + (locator.failureCount ?? 0);
                return (
                  <li key={locator.id} className="locator">
                    <span className="locator__priority">{locator.priority}</span>
                    <span className="locator__strategy">{STRATEGY_LABEL[locator.strategy]}</span>
                    <span className="locator__value" title={locator.value}>
                      {locator.value}
                    </span>
                    {attempts > 0 && (
                      <span className="locator__health">
                        {wins}/{attempts}
                      </span>
                    )}
                  </li>
                );
              })}
          </ul>
        </div>
      ))}
    </div>
  );
}
