import L from "leaflet";
import "leaflet/dist/leaflet.css";
import { useContext, useEffect, useRef, useState } from "react";
import { Field } from "./bridge";
export function Map({ props: p }) {
  const el = useRef(null),
    map = useRef(null),
    dots = useRef([]),
    field = useContext(Field);
  const current = useRef(field);
  current.current = field;
  const markers = p.markers.map((n) => n.props),
    key = JSON.stringify(markers);
  const [notice, setNotice] = useState(""),
    [local, setLocal] = useState("");
  const selected = p.binding ? p.selected : local;
  const choose = (m) => {
    if (current.current.enabled) {
      setLocal(m.label);
      current.current.change(m.label);
    }
  };
  useEffect(() => {
    const handle = L.map(el.current, {
      scrollWheelZoom: false,
      attributionControl: true,
    });
    map.current = handle;
    handle.attributionControl.setPrefix(false);
    const tile = L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      attribution: "© OpenStreetMap contributors",
      maxZoom: 19,
    }).addTo(handle);
    const points = markers.map((m) => [m.lat, m.lng]);
    const controller = new AbortController();
    setNotice("");
    tile.on("tileerror", () => {
      if (!controller.signal.aborted) setNotice((n) => n || "底图暂时无法加载");
    });
    dots.current = markers.map((m, i) => {
      const pin = document.createElement("span");
      pin.textContent = m.icon
        ? __GLYPHS__[m.icon] || String(i + 1)
        : String(i + 1);
      if (m.icon && __GLYPHS__[m.icon]) pin.style.fontFamily = "lucide";
      const dot = L.marker(points[i], {
        title: m.label,
        icon: L.divIcon({
          className: "map-pin",
          html: pin,
          iconSize: [28, 28],
          iconAnchor: [14, 14],
        }),
      }).addTo(handle);
      const text = document.createElement("span");
      text.textContent = [m.label, m.category].filter(Boolean).join(" · ");
      return dot.bindTooltip(text).on("click", () => choose(m));
    });
    if (points.length > 1)
      handle.fitBounds(points, { padding: [22, 22], maxZoom: 16 });
    else handle.setView(points[0] || [0, 0], points.length ? 14 : 2);
    if (p.route && points.length > 1) {
      const path = markers.map((m) => m.lng + "," + m.lat).join(";");
      fetch(
        "https://router.project-osrm.org/route/v1/driving/" +
          path +
          "?overview=full&geometries=geojson",
        { signal: controller.signal },
      )
        .then((r) => r.json())
        .then((r) => {
          if (!r.routes?.[0]?.geometry) throw Error();
          L.geoJSON(r.routes[0].geometry, {
            style: { className: "road-route", color: "#376ac1", weight: 4 },
          }).addTo(handle);
        })
        .catch(() => {
          if (!controller.signal.aborted) setNotice("道路路线暂不可用");
        });
    }
    const observer = new ResizeObserver(() => handle.invalidateSize());
    observer.observe(el.current);
    return () => {
      controller.abort();
      observer.disconnect();
      handle.remove();
    };
  }, [key, p.route]);
  useEffect(() => {
    dots.current.forEach((d, i) => {
      d.getElement()?.classList.toggle(
        "active",
        markers[i]?.label === selected,
      );
      if (markers[i]?.label === selected) d.openTooltip();
    });
  }, [selected, key]);
  return (
    <>
      <div
        ref={el}
        style={{
          height: Math.max(120, Math.min(720, p.height || 260)),
          borderRadius: 12,
        }}
      />
      <div className="places">
        {markers.map((m, i) => (
          <button
            key={i}
            aria-pressed={selected === m.label}
            onClick={() => {
              choose(m);
              map.current.panTo([m.lat, m.lng]);
            }}
          >
            {m.label}
          </button>
        ))}
      </div>
      {notice && <small>{notice}</small>}
    </>
  );
}
export const MapMarker = ({ props: p }) => (
  <span>
    {p.label} · {p.lat}, {p.lng}
  </span>
);
