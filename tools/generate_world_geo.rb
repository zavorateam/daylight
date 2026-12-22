#!/usr/bin/env ruby
# Regenerate the compact DGW1 world geometry asset from Natural Earth 5.1.2 GeoJSON.

require "json"
require "fileutils"

def load_features(path)
  document = JSON.parse(File.read(path))
  raise "Expected a GeoJSON FeatureCollection in #{path}" unless document["type"] == "FeatureCollection"

  document.fetch("features")
end

def quantize_points(points, closed: false)
  quantized = []
  points.each do |point|
    next unless point.is_a?(Array) && point.length >= 2

    lon = [[(Float(point[0]) * 100).round, -18_000].max, 18_000].min
    lat = [[(Float(point[1]) * 100).round, -9_000].max, 9_000].min
    pair = [lon, lat]
    quantized << pair unless quantized.last == pair
  end
  quantized << quantized.first if closed && quantized.length >= 3 && quantized.last != quantized.first
  raise "A geometry line has fewer than two points" if quantized.length < 2
  raise "A geometry line exceeds the DGW1 point-count limit" if quantized.length > 65_535

  quantized
end

def polygon_exteriors(features)
  features.flat_map do |feature|
    geometry = feature["geometry"]
    next [] unless geometry

    case geometry["type"]
    when "Polygon"
      [quantize_points(geometry.fetch("coordinates").first, closed: true)]
    when "MultiPolygon"
      geometry.fetch("coordinates").map do |polygon|
        quantize_points(polygon.first, closed: true)
      end
    else
      []
    end
  end
end

def boundary_lines(features)
  features.flat_map do |feature|
    geometry = feature["geometry"]
    next [] unless geometry

    case geometry["type"]
    when "LineString"
      [quantize_points(geometry.fetch("coordinates"))]
    when "MultiLineString"
      geometry.fetch("coordinates").filter_map do |line|
        quantize_points(line) if line.length >= 2
      end
    else
      []
    end
  end
end

def write_group(io, lines)
  raise "DGW1 group exceeds unsigned-short count" if lines.length > 65_535

  lines.each do |points|
    io.write([points.length].pack("n"))
    points.each { |lon, lat| io.write([lon, lat].pack("s>s>")) }
  end
end

def validate_binary(path, expected_counts)
  File.open(path, "rb") do |io|
    raise "Invalid DGW1 magic" unless io.read(4) == "DGW1"

    counts = io.read(6)&.unpack("n3")
    raise "Truncated DGW1 group header" unless counts == expected_counts

    counts.each do |line_count|
      line_count.times do
        point_count_bytes = io.read(2)
        raise "Truncated DGW1 point count" unless point_count_bytes&.bytesize == 2
        point_count = point_count_bytes.unpack1("n")
        raise "Invalid DGW1 line length" if point_count < 2

        point_count.times do
          point_bytes = io.read(4)
          raise "Truncated DGW1 coordinate" unless point_bytes&.bytesize == 4
          lon, lat = point_bytes.unpack("s>s>")
          raise "DGW1 longitude outside [-180, 180]" unless (-18_000..18_000).cover?(lon)
          raise "DGW1 latitude outside [-90, 90]" unless (-9_000..9_000).cover?(lat)
        end
      end
    end

    raise "Unexpected trailing bytes in DGW1 asset" unless io.read(1).nil?
  end
end

abort "usage: generate_world_geo.rb land.geojson lakes.geojson borders.geojson output.bin" unless ARGV.length == 4

land_path, lakes_path, borders_path, output_path = ARGV
lands = polygon_exteriors(load_features(land_path))
lakes = polygon_exteriors(load_features(lakes_path))
borders = boundary_lines(load_features(borders_path))

FileUtils.mkdir_p(File.dirname(output_path))
File.open(output_path, "wb") do |io|
  io.write("DGW1")
  io.write([lands.length, lakes.length, borders.length].pack("n3"))
  write_group(io, lands)
  write_group(io, lakes)
  write_group(io, borders)
end

validate_binary(output_path, [lands.length, lakes.length, borders.length])

puts "Generated #{output_path}: land=#{lands.length}, lakes=#{lakes.length}, borders=#{borders.length}, bytes=#{File.size(output_path)}"
