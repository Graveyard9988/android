from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import time
class Handler(BaseHTTPRequestHandler):
 def do_GET(self):
  _,i,n=self.path.split('/')
  i,n=int(i),int(n)
  time.sleep((i%9)*.012)
  if n==1 and i%19==0:
   self.send_error(503);return
  if n==1 and i%23==0:
   self.close_connection=True;return
  body=b'' if n==1 and i%30==0 else 'ترجمه'.encode()
  self.send_response(200);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
ThreadingHTTPServer(('127.0.0.1',18787),Handler).serve_forever()
